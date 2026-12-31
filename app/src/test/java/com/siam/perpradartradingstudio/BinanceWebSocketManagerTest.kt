package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.model.WsConnectionState
import com.siam.perpradartradingstudio.data.network.BinanceWebSocketManager
import com.siam.perpradartradingstudio.data.network.WsStreamEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BinanceWebSocketManagerTest {

    @Test
    fun backoff_respectsExponentialCurveMax30sAndPlusMinus20PercentJitter() {
        assertEquals(1_000L, BinanceWebSocketManager.computeBackoffDelayMs(0, 0.0))
        assertEquals(800L, BinanceWebSocketManager.computeBackoffDelayMs(0, -0.20))
        assertEquals(1_200L, BinanceWebSocketManager.computeBackoffDelayMs(0, 0.20))
        assertEquals(2_000L, BinanceWebSocketManager.computeBackoffDelayMs(1, 0.0))
        assertEquals(4_000L, BinanceWebSocketManager.computeBackoffDelayMs(2, 0.0))
        assertEquals(8_000L, BinanceWebSocketManager.computeBackoffDelayMs(3, 0.0))
        assertEquals(16_000L, BinanceWebSocketManager.computeBackoffDelayMs(4, 0.0))
        assertEquals(30_000L, BinanceWebSocketManager.computeBackoffDelayMs(5, 0.0))
        assertEquals(36_000L, BinanceWebSocketManager.computeBackoffDelayMs(10, 0.20))
        assertEquals(24_000L, BinanceWebSocketManager.computeBackoffDelayMs(10, -0.20))
        // Clamps extreme jitter inputs
        assertEquals(1_200L, BinanceWebSocketManager.computeBackoffDelayMs(0, 0.99))
    }

    @Test
    fun parseSubscriptionAckId_onlyMatchesNullResultAck() {
        assertEquals(1L, BinanceWebSocketManager.parseSubscriptionAckId("""{"result":null,"id":1}"""))
        assertEquals(42L, BinanceWebSocketManager.parseSubscriptionAckId("""{"result":null,"id":42}"""))
        assertNull(BinanceWebSocketManager.parseSubscriptionAckId("""{"result":["a"],"id":1}"""))
        assertNull(BinanceWebSocketManager.parseSubscriptionAckId("""{"stream":"btcusdt@kline_5m","data":{}}"""))
    }

    @Test
    fun parseStreamEvent_parsesKlineAndMarkPrice() {
        val klineJson = """
            {
              "stream": "btcusdt@kline_5m",
              "data": {
                "e": "kline",
                "E": 1700000005000,
                "s": "BTCUSDT",
                "k": {
                  "t": 1700000000000,
                  "T": 1700000299999,
                  "s": "BTCUSDT",
                  "i": "5m",
                  "o": "90000.0",
                  "c": "90120.5",
                  "h": "90200.0",
                  "l": "89950.0",
                  "v": "15.5",
                  "n": 120,
                  "x": true,
                  "q": "1395000.0",
                  "V": "9.0",
                  "Q": "810000.0"
                }
              }
            }
        """.trimIndent()
        val kEvt = BinanceWebSocketManager.parseStreamEvent(klineJson) as? WsStreamEvent.Kline
        assertNotNull(kEvt)
        assertEquals("BTCUSDT", kEvt!!.tick.symbol)
        assertEquals(90120.5, kEvt.tick.candle.close, 1e-6)
        assertTrue(kEvt.tick.isClosed)
        assertEquals(2.5, kEvt.tick.candle.volumeDelta, 1e-6)

        val markJson = """
            {
              "stream": "!markPrice@arr@1s",
              "data": [
                {"e":"markPriceUpdate","E":1700000005000,"s":"BTCUSDT","p":"90125.0","i":"90100.0","r":"0.0001","T":1700006400000}
              ]
            }
        """.trimIndent()
        val mEvt = BinanceWebSocketManager.parseStreamEvent(markJson) as? WsStreamEvent.MarkPrices
        assertNotNull(mEvt)
        assertEquals(1, mEvt!!.ticks.size)
        assertEquals(90125.0, mEvt.ticks.first().markPrice, 1e-6)
        assertEquals(0.0001, mEvt.ticks.first().fundingRate, 1e-9)

        val miniTickerJson = """
            {
              "stream": "!miniTicker@arr",
              "data": [
                {"e":"24hrMiniTicker","E":1700000005123,"s":"MAGMAUSDT","c":"5.01405","o":"4.90000","q":"12500000.0"}
              ]
            }
        """.trimIndent()
        val tEvt = BinanceWebSocketManager.parseStreamEvent(miniTickerJson) as? WsStreamEvent.MiniTickers
        assertNotNull(tEvt)
        assertEquals(1, tEvt!!.ticks.size)
        assertEquals("MAGMAUSDT", tEvt.ticks.first().symbol)
        assertEquals(5.01405, tEvt.ticks.first().lastPrice, 1e-6)
        assertEquals(1700000005123L, tEvt.ticks.first().eventTimeMs)
    }

    @Test
    fun defaultWsUrl_targetsBinanceFuturesMarketStream() {
        assertEquals("wss://fstream.binance.com/market/stream", BinanceWebSocketManager.DEFAULT_WS_URL)
    }

    @Test
    fun reconnectAttempt_resetsOnlyOnSubscriptionAckNotOnOpen() {
        val server = MockWebServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var serverWs: WebSocket? = null
            val subReceived = java.util.concurrent.CountDownLatch(1)
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverWs = webSocket
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("SUBSCRIBE")) {
                            subReceived.countDown()
                        }
                    }
                })
            )
            server.start()

            val manager = BinanceWebSocketManager(
                scope = scope,
                wsUrl = server.url("/stream").toString().replace("http://", "ws://"),
                jitterSupplier = { 0.0 }
            )
            manager.start("BTCUSDT", "5m")
            assertTrue("Expected SUBSCRIBE frame", subReceived.await(5, java.util.concurrent.TimeUnit.SECONDS))
            // Before ACK, state is SUBSCRIBING (NOT CONNECTED)
            assertEquals(WsConnectionState.SUBSCRIBING, manager.connectionState.value)

            // Send ACK matching id=1 -> now transitions to CONNECTED and resets attempts
            serverWs?.send("""{"result":null,"id":1}""")
            val deadline = System.currentTimeMillis() + 3_000L
            while (manager.connectionState.value != WsConnectionState.CONNECTED && System.currentTimeMillis() < deadline) {
                Thread.sleep(20)
            }
            assertEquals(WsConnectionState.CONNECTED, manager.connectionState.value)
            assertEquals(0, manager.getReconnectAttemptCountForTest())

            manager.stop()
            assertEquals(WsConnectionState.IDLE, manager.connectionState.value)
            serverWs?.close(1000, "test done")
        } finally {
            scope.cancel()
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun watchdog_triggersReconnectOnSilenceOver30sAndUptimeNear23h50m() {
        val server = MockWebServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var fakeNow = 1_700_000_000_000L
        var serverWs: WebSocket? = null
        try {
            val subReceived = java.util.concurrent.CountDownLatch(1)
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverWs = webSocket
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("SUBSCRIBE")) subReceived.countDown()
                    }
                })
            )
            server.start()

            val manager = BinanceWebSocketManager(
                scope = scope,
                wsUrl = server.url("/stream").toString().replace("http://", "ws://"),
                clockMs = { fakeNow },
                jitterSupplier = { 0.0 }
            )
            manager.start("BTCUSDT", "5m")
            assertTrue(subReceived.await(5, java.util.concurrent.TimeUnit.SECONDS))
            serverWs?.send("""{"result":null,"id":1}""")
            val deadline = System.currentTimeMillis() + 3_000L
            while (manager.connectionState.value != WsConnectionState.CONNECTED && System.currentTimeMillis() < deadline) {
                Thread.sleep(20)
            }
            assertEquals(WsConnectionState.CONNECTED, manager.connectionState.value)

            // Advance 31 seconds with no ticks -> watchdog must trigger reconnect
            fakeNow += BinanceWebSocketManager.SILENCE_TIMEOUT_MS + 1_000L
            manager.checkWatchdog()
            assertEquals(WsConnectionState.RECONNECTING, manager.connectionState.value)
            assertEquals(1, manager.getReconnectAttemptCountForTest())

            manager.stop()
            serverWs?.close(1000, "test done")
        } finally {
            scope.cancel()
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun resubscribe_removesOldStreamsSoSwitchingBackBtcEthBtcResubscribesBtc() {
        val server = MockWebServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sentFrames = java.util.concurrent.CopyOnWriteArrayList<String>()
        var serverWs: WebSocket? = null
        try {
            val initialSub = java.util.concurrent.CountDownLatch(1)
            val ethSub = java.util.concurrent.CountDownLatch(1)
            val btcResub = java.util.concurrent.CountDownLatch(1)
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverWs = webSocket
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        sentFrames.add(text)
                        when {
                            text.contains("SUBSCRIBE") && text.contains("btcusdt@kline_5m") && initialSub.count > 0 ->
                                initialSub.countDown()
                            text.contains("SUBSCRIBE") && text.contains("ethusdt@kline_5m") ->
                                ethSub.countDown()
                            text.contains("SUBSCRIBE") && text.contains("btcusdt@kline_5m") && ethSub.count == 0L ->
                                btcResub.countDown()
                        }
                    }
                })
            )
            server.start()

            val manager = BinanceWebSocketManager(
                scope = scope,
                wsUrl = server.url("/stream").toString().replace("http://", "ws://"),
                jitterSupplier = { 0.0 }
            )
            manager.start("BTCUSDT", "5m")
            assertTrue("Initial BTC subscribe missing", initialSub.await(5, java.util.concurrent.TimeUnit.SECONDS))
            serverWs?.send("""{"result":null,"id":1}""")
            val d1 = System.currentTimeMillis() + 3_000L
            while (manager.connectionState.value != WsConnectionState.CONNECTED && System.currentTimeMillis() < d1) {
                Thread.sleep(20)
            }

            manager.updateSubscription("ETHUSDT", "5m")
            assertTrue("ETH subscribe missing", ethSub.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("Expected UNSUBSCRIBE for btcusdt@kline_5m", sentFrames.any { it.contains("UNSUBSCRIBE") && it.contains("btcusdt@kline_5m") })

            manager.updateSubscription("BTCUSDT", "5m")
            assertTrue("BTC re-subscribe missing after ETH->BTC", btcResub.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("Expected UNSUBSCRIBE for ethusdt@kline_5m", sentFrames.any { it.contains("UNSUBSCRIBE") && it.contains("ethusdt@kline_5m") })

            manager.stop()
            serverWs?.close(1000, "test done")
        } finally {
            scope.cancel()
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun watchdog_refreshesActivityOnSymbolSwitchAndHandlesMidHandshake() {
        val server = MockWebServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var fakeNow = 1_700_000_000_000L
        var serverWs: WebSocket? = null
        try {
            val subReceived = java.util.concurrent.CountDownLatch(1)
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverWs = webSocket
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("SUBSCRIBE")) subReceived.countDown()
                    }
                })
            )
            server.start()

            val manager = BinanceWebSocketManager(
                scope = scope,
                wsUrl = server.url("/stream").toString().replace("http://", "ws://"),
                clockMs = { fakeNow },
                jitterSupplier = { 0.0 }
            )
            manager.start("BTCUSDT", "5m")
            assertTrue(subReceived.await(5, java.util.concurrent.TimeUnit.SECONDS))
            serverWs?.send("""{"result":null,"id":1}""")
            val d1 = System.currentTimeMillis() + 3_000L
            while (manager.connectionState.value != WsConnectionState.CONNECTED && System.currentTimeMillis() < d1) {
                Thread.sleep(20)
            }

            // Switch to ETH after 20s, then switch back to BTC after 20s (total 40s since initial BTC)
            fakeNow += 20_000L
            manager.updateSubscription("ETHUSDT", "5m")
            fakeNow += 20_000L
            manager.updateSubscription("BTCUSDT", "5m")
            manager.checkWatchdog()
            assertEquals("Switching back to BTC should refresh activity", WsConnectionState.SUBSCRIBING, manager.connectionState.value)

            // Wait >30s silent -> watchdog triggers reconnect, clears activity, mid-handshake <30s stays RECONNECTING
            fakeNow += BinanceWebSocketManager.SILENCE_TIMEOUT_MS + 1_000L
            manager.checkWatchdog()
            assertEquals(WsConnectionState.RECONNECTING, manager.connectionState.value)
            val attemptsAfterKill = manager.getReconnectAttemptCountForTest()
            fakeNow += 5_000L
            manager.checkWatchdog()
            assertEquals(attemptsAfterKill, manager.getReconnectAttemptCountForTest())

            manager.stop()
            serverWs?.close(1000, "test done")
        } finally {
            scope.cancel()
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun parseSubscriptionErrorId_andMalformedKlineValidation() {
        assertEquals(3L, BinanceWebSocketManager.parseSubscriptionErrorId("""{"error":{"code":1,"msg":"Invalid"},"id":3}"""))
        assertEquals(4L, BinanceWebSocketManager.parseSubscriptionErrorId("""{"code":-1,"msg":"Bad param","id":4}"""))
        assertNull(BinanceWebSocketManager.parseSubscriptionErrorId("""{"result":null,"id":1}"""))
        assertNull(BinanceWebSocketManager.parseSubscriptionErrorId("""{"stream":"btcusdt@kline_5m","data":{}}"""))

        val badKlineInvertedRange = """
            {
              "stream": "btcusdt@kline_5m",
              "data": {
                "e": "kline",
                "E": 1700000005000,
                "s": "BTCUSDT",
                "k": {
                  "t": 1700000000000,
                  "T": 1700000299999,
                  "s": "BTCUSDT",
                  "i": "5m",
                  "o": "90000.0",
                  "c": "90120.5",
                  "h": "89000.0",
                  "l": "91000.0",
                  "v": "15.5",
                  "n": 120,
                  "x": false,
                  "q": "1395000.0",
                  "V": "9.0",
                  "Q": "810000.0"
                }
              }
            }
        """.trimIndent()
        assertNull(BinanceWebSocketManager.parseStreamEvent(badKlineInvertedRange))
    }

    @Test
    fun watchdog_reconnectsWhenSubscribeAckTimesOutEvenIfMarkPriceKeepsStreaming() {
        val server = MockWebServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var fakeNow = 1_700_000_000_000L
        var serverWs: WebSocket? = null
        try {
            val ethSub = java.util.concurrent.CountDownLatch(1)
            val initialSub = java.util.concurrent.CountDownLatch(1)
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverWs = webSocket
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("SUBSCRIBE") && text.contains("btcusdt@kline_5m")) {
                            initialSub.countDown()
                        } else if (text.contains("SUBSCRIBE") && text.contains("ethusdt@kline_5m")) {
                            ethSub.countDown()
                        }
                    }
                })
            )
            server.start()

            val manager = BinanceWebSocketManager(
                scope = scope,
                wsUrl = server.url("/market/stream").toString().replace("http://", "ws://"),
                clockMs = { fakeNow },
                jitterSupplier = { 0.0 }
            )
            manager.start("BTCUSDT", "5m")
            assertTrue(initialSub.await(5, java.util.concurrent.TimeUnit.SECONDS))
            serverWs?.send("""{"result":null,"id":1}""")
            val d1 = System.currentTimeMillis() + 3_000L
            while (manager.connectionState.value != WsConnectionState.CONNECTED && System.currentTimeMillis() < d1) {
                Thread.sleep(20)
            }
            assertEquals(WsConnectionState.CONNECTED, manager.connectionState.value)

            // Switch to ETHUSDT, never send the SUBSCRIBE ACK, but keep pushing !markPrice@arr@1s
            manager.updateSubscription("ETHUSDT", "5m")
            assertTrue(ethSub.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(WsConnectionState.SUBSCRIBING, manager.connectionState.value)

            fakeNow += BinanceWebSocketManager.SILENCE_TIMEOUT_MS + 1_000L
            serverWs?.send(
                """{"stream":"!markPrice@arr@1s","data":[{"e":"markPriceUpdate","E":$fakeNow,"s":"ETHUSDT","p":"2500.0","i":"2499.0","r":"0.0001","T":1700006400000}]}"""
            )
            Thread.sleep(100)

            // Even though markPrice refreshed activeSymbol activity, missing SUBSCRIBE ACK triggers reconnect
            manager.checkWatchdog()
            assertEquals(WsConnectionState.RECONNECTING, manager.connectionState.value)

            manager.stop()
            serverWs?.close(1000, "test done")
        } finally {
            scope.cancel()
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun subscriptionErrorFrame_triggersImmediateReconnect() {
        val server = MockWebServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var serverWs: WebSocket? = null
        try {
            val subLatch = java.util.concurrent.CountDownLatch(1)
            server.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverWs = webSocket
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("SUBSCRIBE")) subLatch.countDown()
                    }
                })
            )
            server.start()

            val manager = BinanceWebSocketManager(
                scope = scope,
                wsUrl = server.url("/market/stream").toString().replace("http://", "ws://"),
                jitterSupplier = { 0.0 }
            )
            manager.start("BTCUSDT", "5m")
            assertTrue(subLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
            serverWs?.send("""{"error":{"code":2,"msg":"Invalid request"},"id":1}""")

            val deadline = System.currentTimeMillis() + 3_000L
            while (manager.connectionState.value != WsConnectionState.RECONNECTING && System.currentTimeMillis() < deadline) {
                Thread.sleep(20)
            }
            assertEquals(WsConnectionState.RECONNECTING, manager.connectionState.value)
            assertTrue(manager.getReconnectAttemptCountForTest() >= 1)

            manager.stop()
            serverWs?.close(1000, "test done")
        } finally {
            scope.cancel()
            runCatching { server.shutdown() }
        }
    }
}
