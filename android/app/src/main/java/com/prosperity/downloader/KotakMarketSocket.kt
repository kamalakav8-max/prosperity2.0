package com.prosperity.downloader

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class LiveTick(val symbol: String, val token: String, val ltp: Double)

class KotakMarketSocket(
    private val ucc: String,
    private val sessionSid: String,
    private val feedUrl: String,
    private val exchange: String,
    private val contracts: List<OptionContract>,
    private val onStatus: (String) -> Unit,
    private val onTick: (LiveTick) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .build()
    private val contractByToken = contracts.associateBy { it.neoSymbol.substringAfter("|", "") }
    private val dividerByExchangeId = mutableMapOf<Int, Int>()
    private var socket: WebSocket? = null
    private var subscribed = false

    fun connect() {
        val url = feedUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        if (!url.startsWith("wss://")) {
            onStatus("Kotak did not return a secure feedUrl for this session.")
            return
        }
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val auth = JSONObject()
                    .put("user", ucc)
                    .put("auth", sessionSid)
                    .put("format", "native_batch")
                    .put("source", "NEOTRADEAPI")
                    .put("sdk_version", 1.1)
                    .put("sdk_date", date)
                webSocket.send(auth.toString())
                onStatus("Market-data socket opened; authenticating...")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    when (obj.optInt("message_code")) {
                        1119 -> readDividers(obj)
                        1117 -> {
                            readDividers(obj)
                            if (!subscribed) {
                                val tokens = contractsForSubscription()
                                if (tokens.isEmpty()) {
                                    onStatus("No valid option tokens to subscribe.")
                                } else {
                                    val payload = JSONObject()
                                        .put("event", "subscribeScripsLite")
                                        .put("inputtoken", tokens.joinToString(","))
                                        .put("ack_symbol", true)
                                    webSocket.send(payload.toString())
                                    subscribed = true
                                    onStatus("Live feed authenticated; subscribed to ${contractByToken.size} option contracts.")
                                }
                            }
                        }
                        1120 -> onStatus("Kotak market-data authentication failed: ${obj.optString("message")}")
                        1109 -> onStatus("Kotak subscription acknowledgement received.")
                    }
                } catch (e: Exception) {
                    onStatus("Could not read market-data response: ${e.message}")
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                decodeBatch(bytes.toByteArray())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onStatus("Market-data socket error: ${t.message ?: "connection failed"}")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onStatus("Market-data socket closed: $reason")
            }
        })
    }

    private fun contractsForSubscription(): List<String> = contractByToken.keys
        .filter { it.isNotBlank() }
        .map { "$exchange|$it" }

    private fun readDividers(obj: JSONObject) {
        val exchanges = obj.optJSONObject("exchanges") ?: return
        val ids = mapOf("nse_fo" to 2, "bse_fo" to 6)
        ids.forEach { (name, id) ->
            val divider = exchanges.optJSONObject(name)?.optInt("divider", 100) ?: 100
            dividerByExchangeId[id] = divider
        }
    }

    private fun decodeBatch(data: ByteArray) {
        var offset = 0
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        while (offset + 9 <= data.size) {
            val packetLength = buffer.getShort(offset).toInt() and 0xffff
            if (packetLength < 9 || offset + packetLength > data.size) break
            val messageCode = buffer.getShort(offset + 2).toInt() and 0xffff
            val exchangeId = buffer.get(offset + 4).toInt() and 0xff
            val level = buffer.get(offset + 5).toInt() and 0xff
            if (messageCode == 7208 && level == 1 && packetLength >= 54) {
                val token = (buffer.getInt(offset + 9).toLong() and 0xffffffffL).toString()
                val rawPrice = buffer.getInt(offset + 21).toLong() and 0xffffffffL
                val divider = dividerByExchangeId[exchangeId] ?: 100
                val contract = contractByToken[token]
                if (contract != null && divider > 0) {
                    onTick(LiveTick(contract.tradingSymbol, token, rawPrice.toDouble() / divider))
                }
            }
            offset += packetLength
        }
    }

    fun close() {
        socket?.close(1000, "User disconnected")
        socket = null
        client.dispatcher.executorService.shutdown()
    }
}
