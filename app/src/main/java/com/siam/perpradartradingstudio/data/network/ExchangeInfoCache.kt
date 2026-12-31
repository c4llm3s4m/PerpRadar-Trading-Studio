package com.siam.perpradartradingstudio.data.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class SymbolTradingRules(
    val symbol: String,
    val status: String = STATUS_TRADING,
    val minNotional: Double = DEFAULT_MIN_NOTIONAL,
    val stepSize: Double = DEFAULT_STEP_SIZE,
    val minQty: Double = DEFAULT_MIN_QTY,
    val tickSize: Double = DEFAULT_TICK_SIZE,
    val liquidationFeePct: Double = DEFAULT_LIQUIDATION_FEE_PCT
) {
    companion object {
        const val STATUS_TRADING = "TRADING"
        const val DEFAULT_MIN_NOTIONAL = 5.0
        const val DEFAULT_STEP_SIZE = 0.001
        const val DEFAULT_MIN_QTY = 0.001
        const val DEFAULT_TICK_SIZE = 0.0001
        const val DEFAULT_LIQUIDATION_FEE_PCT = 1.50

        fun defaults(symbol: String, status: String = STATUS_TRADING): SymbolTradingRules =
            SymbolTradingRules(symbol = symbol.trim().uppercase(Locale.US), status = status)
    }
}

@Serializable
private data class ExchangeInfoMetaPayload(
    val symbols: List<ExchangeSymbolMetaDto> = emptyList()
)

@Serializable
private data class ExchangeSymbolMetaDto(
    val symbol: String = "",
    val contractType: String = "",
    val status: String = "",
    val quoteAsset: String = "",
    val liquidationFee: String? = null,
    val filters: List<ExchangeFilterDto> = emptyList()
)

@Serializable
private data class ExchangeFilterDto(
    val filterType: String = "",
    val tickSize: String? = null,
    val stepSize: String? = null,
    val minQty: String? = null,
    val notional: String? = null,
    val minNotional: String? = null
)

class ExchangeInfoCache(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val cache = ConcurrentHashMap<String, SymbolTradingRules>()

    @Volatile
    private var lastFetchedAtMs: Long = 0L

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun getRulesOrDefault(symbol: String): SymbolTradingRules {
        val key = symbol.trim().uppercase(Locale.US)
        return cache[key] ?: SymbolTradingRules.defaults(key)
    }

    fun hasCachedRules(): Boolean = cache.isNotEmpty()

    fun updateFromJson(rawJson: String, nowMs: Long = clockMs()): Map<String, SymbolTradingRules> {
        val parsed = runCatching {
            val payload = json.decodeFromString<ExchangeInfoMetaPayload>(rawJson)
            buildMap {
                for (dto in payload.symbols) {
                    if (dto.contractType != "PERPETUAL" || dto.quoteAsset != "USDT") continue
                    val sym = dto.symbol.trim().uppercase(Locale.US)
                    if (sym.isEmpty()) continue
                    var tick = SymbolTradingRules.DEFAULT_TICK_SIZE
                    var step = SymbolTradingRules.DEFAULT_STEP_SIZE
                    var minQty = SymbolTradingRules.DEFAULT_MIN_QTY
                    var minNotional = SymbolTradingRules.DEFAULT_MIN_NOTIONAL
                    for (f in dto.filters) {
                        when (f.filterType) {
                            "PRICE_FILTER" -> f.tickSize?.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { tick = it }
                            "LOT_SIZE" -> {
                                f.stepSize?.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { step = it }
                                f.minQty?.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { minQty = it }
                            }
                            "MIN_NOTIONAL" -> {
                                (f.notional ?: f.minNotional)?.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { minNotional = it }
                            }
                        }
                    }
                    val liqFeePct = dto.liquidationFee?.toDoubleOrNull()
                        ?.takeIf { it.isFinite() && it >= 0.0 }
                        ?.times(100.0)
                        ?: SymbolTradingRules.DEFAULT_LIQUIDATION_FEE_PCT
                    put(
                        sym,
                        SymbolTradingRules(
                            symbol = sym,
                            status = dto.status,
                            minNotional = minNotional,
                            stepSize = step,
                            minQty = minQty,
                            tickSize = tick,
                            liquidationFeePct = liqFeePct
                        )
                    )
                }
            }
        }.getOrDefault(emptyMap())

        if (parsed.isNotEmpty()) {
            cache.clear()
            cache.putAll(parsed)
            lastFetchedAtMs = nowMs
        }
        return cache.toMap()
    }

    fun roundPriceToTick(symbol: String, price: Double): Double {
        if (!price.isFinite() || price <= 0.0) return price
        val tick = getRulesOrDefault(symbol).tickSize
        if (tick <= 0.0 || !tick.isFinite()) return price
        val bdPrice = BigDecimal.valueOf(price)
        val bdTick = BigDecimal.valueOf(tick)
        val steps = bdPrice.divide(bdTick, 0, RoundingMode.HALF_UP)
        return steps.multiply(bdTick).toDouble()
    }

    fun roundQtyToStep(symbol: String, qty: Double): Double {
        if (!qty.isFinite() || qty <= 0.0) return 0.0
        val step = getRulesOrDefault(symbol).stepSize
        if (step <= 0.0 || !step.isFinite()) return qty
        val bdQty = BigDecimal.valueOf(qty)
        val bdStep = BigDecimal.valueOf(step)
        val steps = bdQty.divide(bdStep, 0, RoundingMode.DOWN)
        return steps.multiply(bdStep).toDouble()
    }

    fun priceDecimalsFor(symbol: String): Int {
        val tick = getRulesOrDefault(symbol).tickSize
        if (tick <= 0.0 || !tick.isFinite()) return 4
        val bd = BigDecimal.valueOf(tick).stripTrailingZeros()
        return bd.scale().coerceIn(0, 8)
    }
}
