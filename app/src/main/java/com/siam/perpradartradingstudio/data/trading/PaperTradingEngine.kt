package com.siam.perpradartradingstudio.data.trading

import com.siam.perpradartradingstudio.data.model.EntryTag
import com.siam.perpradartradingstudio.data.model.ExitTag
import com.siam.perpradartradingstudio.data.model.OrderSide
import com.siam.perpradartradingstudio.data.model.OrderType
import com.siam.perpradartradingstudio.data.model.OutcomeClass
import com.siam.perpradartradingstudio.data.model.PaperAccountSnapshot
import com.siam.perpradartradingstudio.data.model.PaperPosition
import com.siam.perpradartradingstudio.data.model.PartialExitSlice
import com.siam.perpradartradingstudio.data.model.PendingLimitOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

data class TradeExecutionCallback(
    val onPositionOpened: (PaperPosition) -> Unit = {},
    val onPositionClosed: (PaperPosition) -> Unit = {}
)

sealed interface OrderActionResult {
    data class Opened(val position: PaperPosition) : OrderActionResult
    data class LimitPlaced(val order: PendingLimitOrder) : OrderActionResult
    data class Rejected(val reason: String) : OrderActionResult
}

/**
 * Standalone discretionary paper trading engine (Spec §5):
 * - Isolated margin only, hard leverage cap 1x..5x.
 * - Market & Limit entries, editable/draggable SL & TP, manual close & partial exits.
 * - Realistic taker fees (~0.05% each side / ~0.10% round trip), 8h funding accrual,
 *   isolated liquidation estimate & auto-liquidation, Gross vs Net PnL, MFE/MAE, hold duration.
 */
class PaperTradingEngine(
    private val storageFile: File? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val callbacks: TradeExecutionCallback = TradeExecutionCallback()
) {
    companion object {
        const val NEUTRAL_BAND_NET_PCT = 0.15 // ±0.15% net return on margin classifies NEUTRAL

        fun computeLiquidationPrice(
            side: OrderSide,
            entryPrice: Double,
            leverage: Int,
            maintenanceMarginRate: Double = PaperPosition.MAINTENANCE_MARGIN_RATE
        ): Double {
            if (entryPrice <= 0.0) return 0.0
            val safeLev = leverage.coerceIn(PaperPosition.MIN_LEVERAGE, PaperPosition.MAX_LEVERAGE)
            val marginFrac = 1.0 / safeLev.toDouble()
            return when (side) {
                OrderSide.LONG -> (entryPrice * (1.0 - marginFrac + maintenanceMarginRate)).coerceAtLeast(entryPrice * 0.001)
                OrderSide.SHORT -> entryPrice * (1.0 + marginFrac - maintenanceMarginRate)
            }
        }

        fun computeGrossPnlUsd(
            side: OrderSide,
            entryPrice: Double,
            exitPrice: Double,
            quantity: Double
        ): Double {
            if (entryPrice <= 0.0 || exitPrice <= 0.0 || quantity <= 0.0) return 0.0
            val diff = when (side) {
                OrderSide.LONG -> exitPrice - entryPrice
                OrderSide.SHORT -> entryPrice - exitPrice
            }
            return diff * quantity
        }

        fun computeReturnOnMarginPct(
            side: OrderSide,
            entryPrice: Double,
            currentPrice: Double,
            leverage: Int
        ): Double {
            if (entryPrice <= 0.0 || currentPrice <= 0.0) return 0.0
            val priceRet = when (side) {
                OrderSide.LONG -> (currentPrice - entryPrice) / entryPrice
                OrderSide.SHORT -> (entryPrice - currentPrice) / entryPrice
            }
            return priceRet * leverage.toDouble() * 100.0
        }

        fun classifyOutcome(netPnlPct: Double): OutcomeClass = when {
            netPnlPct > NEUTRAL_BAND_NET_PCT -> OutcomeClass.POSITIVE
            netPnlPct < -NEUTRAL_BAND_NET_PCT -> OutcomeClass.NEGATIVE
            else -> OutcomeClass.NEUTRAL
        }

        fun estimateRoundTripFeeUsd(notionalUsd: Double, feeRatePct: Double = PaperPosition.DEFAULT_TAKER_FEE_RATE_PCT): Double =
            notionalUsd * (feeRatePct / 100.0) * 2.0
    }

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val lock = Any()

    private val _account = MutableStateFlow(loadState() ?: PaperAccountSnapshot())
    val account: StateFlow<PaperAccountSnapshot> = _account.asStateFlow()

    fun placeOrder(
        symbol: String,
        timeframe: String,
        side: OrderSide,
        orderType: OrderType,
        leverage: Int,
        marginUsd: Double,
        marketPrice: Double,
        limitPrice: Double?,
        stopLossPrice: Double?,
        takeProfitPrice: Double?,
        entryTag: EntryTag,
        note: String,
        decisionBarCloseTimeMs: Long,
        nextFundingTimeMs: Long? = null
    ): OrderActionResult {
        val now = clockMs()
        val safeLev = leverage.coerceIn(PaperPosition.MIN_LEVERAGE, PaperPosition.MAX_LEVERAGE)
        if (!marginUsd.isFinite() || marginUsd <= 0.0) {
            return OrderActionResult.Rejected("Margin must be > $0")
        }
        val execPrice = if (orderType == OrderType.LIMIT) limitPrice ?: 0.0 else marketPrice
        if (!execPrice.isFinite() || execPrice <= 0.0) {
            return OrderActionResult.Rejected("Invalid ${orderType.label} price")
        }

        // Validate SL/TP orientation if supplied
        if (stopLossPrice != null && stopLossPrice > 0.0) {
            if (side == OrderSide.LONG && stopLossPrice >= execPrice) {
                return OrderActionResult.Rejected("LONG stop loss must be below entry")
            }
            if (side == OrderSide.SHORT && stopLossPrice <= execPrice) {
                return OrderActionResult.Rejected("SHORT stop loss must be above entry")
            }
        }
        if (takeProfitPrice != null && takeProfitPrice > 0.0) {
            if (side == OrderSide.LONG && takeProfitPrice <= execPrice) {
                return OrderActionResult.Rejected("LONG take profit must be above entry")
            }
            if (side == OrderSide.SHORT && takeProfitPrice >= execPrice) {
                return OrderActionResult.Rejected("SHORT take profit must be below entry")
            }
        }

        val opened: PaperPosition?
        val placed: PendingLimitOrder?
        synchronized(lock) {
            val snap = _account.value
            val notional = marginUsd * safeLev
            val entryFee = notional * (PaperPosition.DEFAULT_TAKER_FEE_RATE_PCT / 100.0)
            if (marginUsd + entryFee > snap.freeEquityUsd + 1e-6) {
                return OrderActionResult.Rejected("Insufficient free margin")
            }

            if (orderType == OrderType.LIMIT) {
                val order = PendingLimitOrder(
                    id = "lim_${UUID.randomUUID().toString().take(8)}",
                    symbol = symbol.uppercase(),
                    timeframe = timeframe,
                    side = side,
                    leverage = safeLev,
                    marginUsd = marginUsd,
                    limitPrice = execPrice,
                    stopLossPrice = stopLossPrice?.takeIf { it > 0.0 },
                    takeProfitPrice = takeProfitPrice?.takeIf { it > 0.0 },
                    entryTag = entryTag,
                    note = note.trim(),
                    placedAtMs = now,
                    decisionBarCloseTimeMs = decisionBarCloseTimeMs,
                    reservedFeeUsd = entryFee
                )
                val updated = recomputeTotalsLocked(
                    snap.copy(
                        freeEquityUsd = (snap.freeEquityUsd - marginUsd - entryFee).coerceAtLeast(0.0),
                        pendingOrders = snap.pendingOrders + order
                    )
                )
                commitLocked(updated)
                placed = order
                opened = null
            } else {
                val qty = notional / execPrice
                val liqPrice = computeLiquidationPrice(side, execPrice, safeLev)
                val pos = PaperPosition(
                    id = "pos_${UUID.randomUUID().toString().take(8)}",
                    symbol = symbol.uppercase(),
                    timeframe = timeframe,
                    side = side,
                    orderType = OrderType.MARKET,
                    leverage = safeLev,
                    isolatedMarginOnly = true,
                    initialMarginUsd = marginUsd,
                    remainingMarginUsd = marginUsd,
                    initialNotionalUsd = notional,
                    remainingNotionalUsd = notional,
                    remainingQuantity = qty,
                    entryPrice = execPrice,
                    currentPrice = execPrice,
                    stopLossPrice = stopLossPrice?.takeIf { it > 0.0 },
                    takeProfitPrice = takeProfitPrice?.takeIf { it > 0.0 },
                    liquidationPrice = liqPrice,
                    takerFeeRatePct = PaperPosition.DEFAULT_TAKER_FEE_RATE_PCT,
                    entryFeeUsd = entryFee,
                    lastFundingSettledAtMs = now,
                    scheduledFundingTimeMs = nextFundingTimeMs?.takeIf { it > now },
                    entryTag = entryTag,
                    note = note.trim(),
                    decisionBarCloseTimeMs = decisionBarCloseTimeMs,
                    entryExecutionTimeMs = now,
                    intraBarDeltaMs = (now - decisionBarCloseTimeMs).coerceAtLeast(0L)
                )
                val updated = recomputeTotalsLocked(
                    snap.copy(
                        freeEquityUsd = (snap.freeEquityUsd - marginUsd - entryFee).coerceAtLeast(0.0),
                        realizedNetPnlUsd = snap.realizedNetPnlUsd - entryFee,
                        totalFeesPaidUsd = snap.totalFeesPaidUsd + entryFee,
                        openPositions = snap.openPositions + pos
                    )
                )
                commitLocked(updated)
                opened = pos
                placed = null
            }
        }

        if (opened != null) {
            callbacks.onPositionOpened(opened)
            return OrderActionResult.Opened(opened)
        }
        return OrderActionResult.LimitPlaced(placed!!)
    }

    fun cancelLimitOrder(orderId: String): Boolean {
        synchronized(lock) {
            val snap = _account.value
            val target = snap.pendingOrders.firstOrNull { it.id == orderId } ?: return false
            val updated = recomputeTotalsLocked(
                snap.copy(
                    freeEquityUsd = snap.freeEquityUsd + target.marginUsd + target.reservedFeeUsd,
                    pendingOrders = snap.pendingOrders.filterNot { it.id == orderId }
                )
            )
            commitLocked(updated)
            return true
        }
    }

    fun updateSlTp(positionId: String, newStopLoss: Double?, newTakeProfit: Double?): Boolean {
        synchronized(lock) {
            val snap = _account.value
            val idx = snap.openPositions.indexOfFirst { it.id == positionId }
            if (idx < 0) return false
            val pos = snap.openPositions[idx]
            var rejectedInvalid = false
            val nextSl = if (newStopLoss == null) {
                null
            } else if (newStopLoss.isFinite() && newStopLoss > 0.0 &&
                ((pos.side == OrderSide.LONG && newStopLoss < pos.currentPrice) ||
                    (pos.side == OrderSide.SHORT && newStopLoss > pos.currentPrice))
            ) {
                newStopLoss
            } else {
                rejectedInvalid = true
                pos.stopLossPrice
            }
            val nextTp = if (newTakeProfit == null) {
                null
            } else if (newTakeProfit.isFinite() && newTakeProfit > 0.0 &&
                ((pos.side == OrderSide.LONG && newTakeProfit > pos.currentPrice) ||
                    (pos.side == OrderSide.SHORT && newTakeProfit < pos.currentPrice))
            ) {
                newTakeProfit
            } else {
                rejectedInvalid = true
                pos.takeProfitPrice
            }
            if (rejectedInvalid && nextSl == pos.stopLossPrice && nextTp == pos.takeProfitPrice) {
                return false
            }
            val updatedList = snap.openPositions.toMutableList()
            updatedList[idx] = pos.copy(
                stopLossPrice = nextSl,
                takeProfitPrice = nextTp
            )
            commitLocked(snap.copy(openPositions = updatedList))
            return true
        }
    }

    fun closePosition(
        positionId: String,
        exitPrice: Double,
        exitTag: ExitTag,
        fraction: Double = 1.0
    ): PaperPosition? {
        if (!exitPrice.isFinite() || exitPrice <= 0.0) return null
        val safeFraction = fraction.coerceIn(0.01, 1.0)
        val isFullClose = safeFraction >= 0.999
        val now = clockMs()
        val closedForCallback: PaperPosition?

        synchronized(lock) {
            val snap = _account.value
            val pos = snap.openPositions.firstOrNull { it.id == positionId } ?: return null

            val closeQty = if (isFullClose) pos.remainingQuantity else pos.remainingQuantity * safeFraction
            val closeMargin = if (isFullClose) pos.remainingMarginUsd else pos.remainingMarginUsd * safeFraction
            val closeNotional = if (isFullClose) pos.remainingNotionalUsd else pos.remainingNotionalUsd * safeFraction

            val grossSlice = computeGrossPnlUsd(pos.side, pos.entryPrice, exitPrice, closeQty)
            val exitFeeSlice = closeNotional * (pos.takerFeeRatePct / 100.0)
            val entryFeeSlice = if (isFullClose) {
                pos.entryFeeUsd * (closeMargin / pos.initialMarginUsd.coerceAtLeast(1e-6))
            } else {
                pos.entryFeeUsd * (closeMargin / pos.initialMarginUsd.coerceAtLeast(1e-6))
            }
            val netSlice = grossSlice - exitFeeSlice - entryFeeSlice
            val returnPct = computeReturnOnMarginPct(pos.side, pos.entryPrice, exitPrice, pos.leverage)
            val newMfe = maxOf(pos.mfePct, returnPct)
            val newMae = minOf(pos.maePct, returnPct)

            val slice = PartialExitSlice(
                timestampMs = now,
                exitPrice = exitPrice,
                fractionClosed = closeMargin / pos.initialMarginUsd.coerceAtLeast(1e-6),
                notionalClosedUsd = closeNotional,
                grossPnlUsd = grossSlice,
                exitFeeUsd = exitFeeSlice,
                netPnlUsd = netSlice,
                exitTag = exitTag
            )

            // Credit free equity with returned margin + grossSlice - exitFeeSlice (entryFee was already debited on open)
            val equityCredit = (closeMargin + grossSlice - exitFeeSlice).coerceAtLeast(0.0)
            val realizedDelta = equityCredit - closeMargin
            val nextGrossTotal = pos.realizedGrossPnlUsd + grossSlice
            val nextExitFeeTotal = pos.exitFeeUsd + exitFeeSlice
            val nextNetTotal = (nextGrossTotal - pos.entryFeeUsd - nextExitFeeTotal - pos.fundingPaidUsd)
                .coerceAtLeast(-pos.initialMarginUsd)

            if (isFullClose) {
                val netPctTotal = if (pos.initialMarginUsd > 0.0) {
                    (nextNetTotal / pos.initialMarginUsd) * 100.0
                } else 0.0
                val finalized = pos.copy(
                    remainingMarginUsd = 0.0,
                    remainingNotionalUsd = 0.0,
                    remainingQuantity = 0.0,
                    currentPrice = exitPrice,
                    exitPrice = exitPrice,
                    exitFeeUsd = nextExitFeeTotal,
                    mfePct = newMfe,
                    maePct = newMae,
                    grossUnrealizedPnlUsd = 0.0,
                    netUnrealizedPnlUsd = 0.0,
                    unrealizedPnlPct = 0.0,
                    realizedGrossPnlUsd = nextGrossTotal,
                    realizedNetPnlUsd = nextNetTotal,
                    realizedNetPnlPct = netPctTotal,
                    partialExits = pos.partialExits + slice,
                    exitTag = exitTag,
                    closedAtMs = now,
                    holdDurationMs = (now - pos.entryExecutionTimeMs).coerceAtLeast(0L),
                    outcomeClass = classifyOutcome(netPctTotal),
                    isOpen = false
                )
                val updated = recomputeTotalsLocked(
                    snap.copy(
                        freeEquityUsd = snap.freeEquityUsd + equityCredit,
                        realizedNetPnlUsd = snap.realizedNetPnlUsd + realizedDelta,
                        totalFeesPaidUsd = snap.totalFeesPaidUsd + exitFeeSlice,
                        openPositions = snap.openPositions.filterNot { it.id == positionId },
                        closedPositions = listOf(finalized) + snap.closedPositions
                    )
                )
                commitLocked(updated)
                closedForCallback = finalized
            } else {
                val remainMargin = (pos.remainingMarginUsd - closeMargin).coerceAtLeast(0.0)
                val remainNotional = (pos.remainingNotionalUsd - closeNotional).coerceAtLeast(0.0)
                val remainQty = (pos.remainingQuantity - closeQty).coerceAtLeast(0.0)
                val remGross = computeGrossPnlUsd(pos.side, pos.entryPrice, exitPrice, remainQty)
                val remEstExitFee = remainNotional * (pos.takerFeeRatePct / 100.0)
                val remFrac = remainMargin / pos.initialMarginUsd.coerceAtLeast(1e-6)
                val remEntryFee = pos.entryFeeUsd * remFrac
                val remFunding = pos.fundingPaidUsd * remFrac
                val updatedPos = pos.copy(
                    remainingMarginUsd = remainMargin,
                    remainingNotionalUsd = remainNotional,
                    remainingQuantity = remainQty,
                    currentPrice = exitPrice,
                    exitFeeUsd = nextExitFeeTotal,
                    mfePct = newMfe,
                    maePct = newMae,
                    grossUnrealizedPnlUsd = remGross,
                    netUnrealizedPnlUsd = remGross - remEntryFee - remEstExitFee - remFunding,
                    unrealizedPnlPct = returnPct,
                    realizedGrossPnlUsd = nextGrossTotal,
                    realizedNetPnlUsd = nextNetTotal,
                    partialExits = pos.partialExits + slice,
                    holdDurationMs = (now - pos.entryExecutionTimeMs).coerceAtLeast(0L)
                )
                val updated = recomputeTotalsLocked(
                    snap.copy(
                        freeEquityUsd = snap.freeEquityUsd + equityCredit,
                        realizedNetPnlUsd = snap.realizedNetPnlUsd + realizedDelta,
                        totalFeesPaidUsd = snap.totalFeesPaidUsd + exitFeeSlice,
                        openPositions = snap.openPositions.map { if (it.id == positionId) updatedPos else it }
                    )
                )
                commitLocked(updated)
                closedForCallback = null
            }
        }

        if (closedForCallback != null) {
            callbacks.onPositionClosed(closedForCallback)
        }
        return closedForCallback
    }

    /**
     * Evaluates live mark price tick against:
     * 1. Pending LIMIT order fills
     * 2. Funding accrual across 8h intervals
     * 3. MFE / MAE / hold duration / live unrealized PnL
     * 4. Automatic SL / TP / Liquidation triggers
     */
    fun onMarketPriceTick(
        symbol: String,
        markPrice: Double,
        fundingRate: Double? = null,
        nextFundingTimeMs: Long? = null,
        latestClosedBarCloseTimeMs: Long? = null
    ) {
        if (!markPrice.isFinite() || markPrice <= 0.0) return
        val normSym = symbol.uppercase()
        val now = clockMs()
        val openedNow = ArrayList<PaperPosition>()
        val closedNow = ArrayList<Pair<PaperPosition, ExitTag>>()

        synchronized(lock) {
            var snap = _account.value
            val hasMatchingOpen = snap.openPositions.any { it.symbol == normSym }
            val hasMatchingPending = snap.pendingOrders.any { it.symbol == normSym }
            if (!hasMatchingOpen && !hasMatchingPending) return

            // 1. Check LIMIT fills
            val stillPending = ArrayList<PendingLimitOrder>(snap.pendingOrders.size)
            val newPositions = ArrayList<PaperPosition>()
            var feeDelta = 0.0
            var realizedDeltaTotal = 0.0
            var freeEq = snap.freeEquityUsd
            for (ord in snap.pendingOrders) {
                if (ord.symbol != normSym) {
                    stillPending.add(ord)
                    continue
                }
                val filled = (ord.side == OrderSide.LONG && markPrice <= ord.limitPrice) ||
                    (ord.side == OrderSide.SHORT && markPrice >= ord.limitPrice)
                if (!filled) {
                    stillPending.add(ord)
                    continue
                }
                val fillPrice = ord.limitPrice
                val notional = ord.marginUsd * ord.leverage
                val expectedFee = notional * (PaperPosition.DEFAULT_TAKER_FEE_RATE_PCT / 100.0)
                val fillEntryFee = if (ord.reservedFeeUsd > 0.0) {
                    ord.reservedFeeUsd
                } else {
                    val oldFree = freeEq
                    freeEq = (freeEq - expectedFee).coerceAtLeast(0.0)
                    oldFree - freeEq
                }
                val fillDecisionBarCloseMs = latestClosedBarCloseTimeMs?.takeIf { it > 0L } ?: ord.decisionBarCloseTimeMs
                val qty = notional / fillPrice
                val pos = PaperPosition(
                    id = "pos_${UUID.randomUUID().toString().take(8)}",
                    symbol = ord.symbol,
                    timeframe = ord.timeframe,
                    side = ord.side,
                    orderType = OrderType.LIMIT,
                    leverage = ord.leverage,
                    isolatedMarginOnly = true,
                    initialMarginUsd = ord.marginUsd,
                    remainingMarginUsd = ord.marginUsd,
                    initialNotionalUsd = notional,
                    remainingNotionalUsd = notional,
                    remainingQuantity = qty,
                    entryPrice = fillPrice,
                    currentPrice = markPrice,
                    stopLossPrice = ord.stopLossPrice,
                    takeProfitPrice = ord.takeProfitPrice,
                    liquidationPrice = computeLiquidationPrice(ord.side, fillPrice, ord.leverage),
                    entryFeeUsd = fillEntryFee,
                    lastFundingSettledAtMs = now,
                    scheduledFundingTimeMs = nextFundingTimeMs?.takeIf { it > now },
                    entryTag = ord.entryTag,
                    note = ord.note,
                    decisionBarCloseTimeMs = fillDecisionBarCloseMs,
                    entryExecutionTimeMs = now,
                    intraBarDeltaMs = (now - fillDecisionBarCloseMs).coerceAtLeast(0L)
                )
                feeDelta += fillEntryFee
                realizedDeltaTotal -= fillEntryFee
                newPositions.add(pos)
                openedNow.add(pos)
            }

            // 2. Update open positions, funding, MFE/MAE & detect triggers
            var fundingDeltaTotal = 0.0
            val updatedOpen = ArrayList<PaperPosition>(snap.openPositions.size + newPositions.size)
            for (rawPos in snap.openPositions + newPositions) {
                if (rawPos.symbol != normSym) {
                    updatedOpen.add(rawPos)
                    continue
                }

                var pos = rawPos
                // Funding settlement check (8h interval, handles Binance rolled nextFundingTimeMs)
                val lastSettled = pos.lastFundingSettledAtMs.coerceAtLeast(pos.entryExecutionTimeMs)
                val validNextFunding = nextFundingTimeMs?.takeIf { it > 0L }
                val observedDueTime = pos.scheduledFundingTimeMs?.takeIf { it > 0L }
                val dueByObservedSchedule = observedDueTime != null && now >= observedDueTime && lastSettled < observedDueTime
                val dueByNextTime = validNextFunding != null && now >= validNextFunding && lastSettled < validNextFunding
                val dueByRolledInterval = if (validNextFunding != null) {
                    val prevFundingTime = validNextFunding - PaperPosition.FUNDING_INTERVAL_MS
                    prevFundingTime > 0L && now >= prevFundingTime && lastSettled < prevFundingTime
                } else false
                val dueByClockBoundary = validNextFunding == null &&
                    (now / PaperPosition.FUNDING_INTERVAL_MS) > (lastSettled / PaperPosition.FUNDING_INTERVAL_MS)

                if ((dueByObservedSchedule || dueByNextTime || dueByRolledInterval || dueByClockBoundary) &&
                    fundingRate != null && fundingRate.isFinite()
                ) {
                    // Positive rate -> LONG pays, SHORT receives
                    val fundingCost = if (pos.side == OrderSide.LONG) {
                        pos.remainingNotionalUsd * fundingRate
                    } else {
                        -pos.remainingNotionalUsd * fundingRate
                    }
                    val oldFree = freeEq
                    freeEq = (freeEq - fundingCost).coerceAtLeast(0.0)
                    val actualFundingDebit = oldFree - freeEq
                    fundingDeltaTotal += actualFundingDebit
                    realizedDeltaTotal -= actualFundingDebit
                    val settledMarker = listOfNotNull(
                        observedDueTime?.takeIf { dueByObservedSchedule },
                        validNextFunding?.takeIf { dueByNextTime },
                        validNextFunding?.let { it - PaperPosition.FUNDING_INTERVAL_MS }?.takeIf { dueByRolledInterval }
                    ).maxOrNull() ?: now
                    pos = pos.copy(
                        fundingPaidUsd = pos.fundingPaidUsd + actualFundingDebit,
                        lastFundingSettledAtMs = maxOf(settledMarker, now),
                        scheduledFundingTimeMs = validNextFunding?.takeIf { it > now }
                    )
                } else if (validNextFunding != null && validNextFunding > now && pos.scheduledFundingTimeMs != validNextFunding) {
                    pos = pos.copy(scheduledFundingTimeMs = validNextFunding)
                }

                val gross = computeGrossPnlUsd(pos.side, pos.entryPrice, markPrice, pos.remainingQuantity)
                val estExitFee = pos.remainingNotionalUsd * (pos.takerFeeRatePct / 100.0)
                val remFrac = pos.remainingMarginUsd / pos.initialMarginUsd.coerceAtLeast(1e-6)
                val remEntryFee = pos.entryFeeUsd * remFrac
                val remFunding = pos.fundingPaidUsd * remFrac
                val netUnreal = gross - remEntryFee - estExitFee - remFunding
                val roiPct = computeReturnOnMarginPct(pos.side, pos.entryPrice, markPrice, pos.leverage)

                pos = pos.copy(
                    currentPrice = markPrice,
                    grossUnrealizedPnlUsd = gross,
                    netUnrealizedPnlUsd = netUnreal,
                    unrealizedPnlPct = roiPct,
                    mfePct = maxOf(pos.mfePct, roiPct),
                    maePct = minOf(pos.maePct, roiPct),
                    holdDurationMs = (now - pos.entryExecutionTimeMs).coerceAtLeast(0L)
                )

                val triggerExitTag: ExitTag? = when {
                    (pos.side == OrderSide.LONG && markPrice <= pos.liquidationPrice) ||
                        (pos.side == OrderSide.SHORT && markPrice >= pos.liquidationPrice) -> ExitTag.LIQUIDATION
                    pos.stopLossPrice != null && ((pos.side == OrderSide.LONG && markPrice <= pos.stopLossPrice) ||
                        (pos.side == OrderSide.SHORT && markPrice >= pos.stopLossPrice)) -> ExitTag.MANUAL_STOP
                    pos.takeProfitPrice != null && ((pos.side == OrderSide.LONG && markPrice >= pos.takeProfitPrice) ||
                        (pos.side == OrderSide.SHORT && markPrice <= pos.takeProfitPrice)) -> ExitTag.PROFIT_TARGET_HIT
                    else -> null
                }

                updatedOpen.add(pos)
                if (triggerExitTag != null) {
                    closedNow.add(pos to triggerExitTag)
                }
            }

            snap = recomputeTotalsLocked(
                snap.copy(
                    freeEquityUsd = freeEq,
                    realizedNetPnlUsd = snap.realizedNetPnlUsd + realizedDeltaTotal,
                    totalFeesPaidUsd = snap.totalFeesPaidUsd + feeDelta,
                    totalFundingPaidUsd = snap.totalFundingPaidUsd + fundingDeltaTotal,
                    pendingOrders = stillPending,
                    openPositions = updatedOpen
                )
            )
            commitLocked(snap, persist = openedNow.isNotEmpty() || fundingDeltaTotal != 0.0)
        }

        // Fire open callbacks before auto-close callbacks so harvester registers t0 first
        openedNow.forEach { callbacks.onPositionOpened(it) }
        closedNow.forEach { (pos, tag) ->
            val triggerPrice = when (tag) {
                ExitTag.LIQUIDATION -> pos.liquidationPrice
                ExitTag.MANUAL_STOP -> pos.stopLossPrice ?: markPrice
                ExitTag.PROFIT_TARGET_HIT -> pos.takeProfitPrice ?: markPrice
                else -> markPrice
            }
            closePosition(pos.id, triggerPrice, tag, fraction = 1.0)
        }
    }

    fun resetAccount(initialBalanceUsd: Double = PaperAccountSnapshot.INITIAL_EQUITY_USD) {
        synchronized(lock) {
            commitLocked(
                PaperAccountSnapshot(
                    initialBalanceUsd = initialBalanceUsd,
                    freeEquityUsd = initialBalanceUsd
                )
            )
        }
    }

    private fun recomputeTotalsLocked(snap: PaperAccountSnapshot): PaperAccountSnapshot {
        val openLocked = snap.openPositions.sumOf { it.remainingMarginUsd }
        val pendingLocked = snap.pendingOrders.sumOf { it.marginUsd + it.reservedFeeUsd }
        // Entry fee and funding are already reflected in freeEquityUsd & realizedNetPnlUsd;
        // account unrealizedNetPnlUsd counts only open gross PnL minus estimated exit fee (clamped to isolated margin).
        val unreal = snap.openPositions.sumOf { p ->
            (p.grossUnrealizedPnlUsd - p.remainingNotionalUsd * (p.takerFeeRatePct / 100.0))
                .coerceAtLeast(-p.remainingMarginUsd)
        }
        return snap.copy(
            lockedMarginUsd = openLocked + pendingLocked,
            unrealizedNetPnlUsd = unreal
        )
    }

    private fun commitLocked(next: PaperAccountSnapshot, persist: Boolean = true) {
        _account.value = next
        val targetFile = storageFile
        if (persist && targetFile != null) {
            runCatching {
                targetFile.parentFile?.mkdirs()
                val tmp = File(targetFile.parentFile, "${targetFile.name}.tmp")
                tmp.writeText(json.encodeToString(PaperAccountSnapshot.serializer(), next))
                if (!tmp.renameTo(targetFile)) {
                    targetFile.writeText(tmp.readText())
                    tmp.delete()
                }
            }
        }
    }

    private fun loadState(): PaperAccountSnapshot? {
        val f = storageFile ?: return null
        if (!f.exists() || f.length() == 0L) return null
        return runCatching {
            json.decodeFromString(PaperAccountSnapshot.serializer(), f.readText())
        }.getOrNull()
    }
}
