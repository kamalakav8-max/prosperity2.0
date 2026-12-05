package com.prosperity.downloader

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException
import java.util.concurrent.TimeUnit

data class NeoSession(val baseUrl: String, val sessionToken: String, val sessionSid: String, val feedUrl: String)
data class OptionContract(val neoSymbol: String, val tradingSymbol: String, val optionType: String, val strike: Double, val moneyness: String, val ltp: Double, val high: Double, val low: Double)

class KotakNeoApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun request(url: String, headers: Map<String, String>, body: String? = null): JSONObject {
        val builder = Request.Builder().url(url)
        headers.forEach { (key, value) -> builder.addHeader(key, value) }
        if (body != null) builder.post(body.toRequestBody(jsonType))
        val response = client.newCall(builder.build()).execute()
        response.use {
            val text = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw IOException("Kotak API HTTP ${it.code}: ${extractMessage(text)}")
            val obj = JSONObject(text)
            if (obj.optString("status").equals("error", true) || obj.optString("stat").equals("Not_Ok", true)) {
                throw IOException(extractMessage(text))
            }
            return obj
        }
    }

    private fun extractMessage(text: String): String = try {
        val o = JSONObject(text)
        o.optString("message", o.optString("emsg", o.optString("error", "Request failed")))
    } catch (_: Exception) { "Request failed. Check API access and try again." }

    fun login(accessToken: String, mobile: String, ucc: String, totp: String, mpin: String): NeoSession {
        val loginHeaders = mapOf(
            "Authorization" to accessToken,
            "neo-fin-key" to "neotradeapi",
            "Content-Type" to "application/json"
        )
        val first = request(
            "https://mis.kotaksecurities.com/login/1.0/tradeApiLogin",
            loginHeaders,
            JSONObject().put("mobileNumber", mobile).put("ucc", ucc).put("totp", totp).toString()
        ).getJSONObject("data")

        val viewToken = first.getString("token")
        val viewSid = first.getString("sid")
        val secondHeaders = loginHeaders + mapOf("sid" to viewSid, "Auth" to viewToken)
        val second = request(
            "https://mis.kotaksecurities.com/login/1.0/tradeApiValidate",
            secondHeaders,
            JSONObject().put("mpin", mpin).toString()
        ).getJSONObject("data")
        return NeoSession(
            baseUrl = second.getString("baseUrl").trimEnd('/'),
            sessionToken = second.getString("token"),
            sessionSid = second.optString("sid", second.optString("Sid")),
            feedUrl = second.optString("feedUrl")
        )
    }

    fun expiries(session: NeoSession, accessToken: String, underlying: String, exchange: String): List<String> {
        val url = HttpUrl.parse("${session.baseUrl}/market-data/1.0/watchlist/expiries")!!.newBuilder()
            .addQueryParameter("underlying", underlying)
            .addQueryParameter("exchange", exchange)
            .build()
        val obj = request(url.toString(), mapOf("Authorization" to accessToken, "Content-Type" to "application/json"))
        val array = obj.optJSONArray("expiries") ?: obj.optJSONObject("data")?.optJSONArray("expiries") ?: JSONArray()
        return (0 until array.length()).map { array.getString(it) }
    }

    fun optionChain(session: NeoSession, accessToken: String, underlying: String, exchange: String, expiry: String, count: Int): List<OptionContract> {
        val url = HttpUrl.parse("${session.baseUrl}/market-data/1.0/watchlist/option-chain")!!.newBuilder()
            .addQueryParameter("exchange", exchange)
            .addQueryParameter("underlying", underlying)
            .addQueryParameter("expiry", expiry)
            .addQueryParameter("instrument_type", "option")
            .addQueryParameter("count", count.toString())
            .build()
        val root = request(url.toString(), mapOf("Authorization" to accessToken, "Content-Type" to "application/json"))
        val data = root.optJSONObject("data") ?: root
        val contracts = mutableListOf<OptionContract>()
        listOf("call" to "CE", "put" to "PE").forEach { (key, fallbackType) ->
            val rows = data.optJSONArray(key) ?: JSONArray()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val inst = row.optJSONObject("instrument") ?: continue
                val quote = row.optJSONObject("quote") ?: JSONObject()
                contracts += OptionContract(
                    neoSymbol = inst.optString("neoSymbol"),
                    tradingSymbol = inst.optString("symbol"),
                    optionType = inst.optString("optionType", fallbackType),
                    strike = inst.optString("strikePrice").toDoubleOrNull() ?: 0.0,
                    moneyness = inst.optString("moneyness"),
                    ltp = quote.optString("ltp").toDoubleOrNull() ?: 0.0,
                    high = quote.optString("high").toDoubleOrNull() ?: 0.0,
                    low = quote.optString("low").toDoubleOrNull() ?: 0.0
                )
            }
        }
        return contracts
    }

    fun historical(session: NeoSession, accessToken: String, neoSymbol: String, from: String, to: String, interval: String): JSONArray {
        val url = HttpUrl.parse("${session.baseUrl}/market-data/1.0/historical/details")!!.newBuilder()
            .addQueryParameter("neosymbol", neoSymbol)
            .addQueryParameter("fromdate", from)
            .addQueryParameter("todate", to)
            .addQueryParameter("interval", interval)
            .build()
        val root = request(url.toString(), mapOf("Authorization" to accessToken, "Content-Type" to "application/json"))
        return root.optJSONObject("data")?.optJSONArray("candles") ?: JSONArray()
    }
}
