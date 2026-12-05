package com.prosperity.downloader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { ProsperityDownloaderScreen() } }
    }
}

private fun csvCell(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""

@Composable
private fun ProsperityDownloaderScreen() {
    val context = LocalContext.current
    val api = remember { KotakNeoApi() }
    val scope = rememberCoroutineScope()

    var accessToken by remember { mutableStateOf("") }
    var mobile by remember { mutableStateOf("") }
    var ucc by remember { mutableStateOf("") }
    var totp by remember { mutableStateOf("") }
    var mpin by remember { mutableStateOf("") }
    var session by remember { mutableStateOf<NeoSession?>(null) }

    var index by remember { mutableStateOf("NIFTY") }
    var strikeRange by remember { mutableIntStateOf(20) }
    var side by remember { mutableStateOf("Both") }
    var expiries by remember { mutableStateOf(emptyList<String>()) }
    var expiry by remember { mutableStateOf("") }
    var contracts by remember { mutableStateOf(emptyList<OptionContract>()) }
    var fromDate by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(System.currentTimeMillis() - 86400000L * 5))) }
    var toDate by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
    var interval by remember { mutableStateOf("5min") }
    var status by remember { mutableStateOf("Enter your Kotak API details to connect. Credentials are used in memory only and are not saved.") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var csvToSave by remember { mutableStateOf<String?>(null) }
    var marketSocket by remember { mutableStateOf<KotakMarketSocket?>(null) }
    var liveTicks by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
    var liveHistory by remember { mutableStateOf(emptyList<LiveTick>()) }

    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(csvToSave.orEmpty()) }
            }.onSuccess { status = "CSV saved to your selected location." }
                .onFailure { status = "Could not save CSV: ${it.message}" }
        }
        csvToSave = null
    }

    fun exchange() = if (index == "NIFTY") "nse_fo" else "bse_fo"
    fun startSaveCsv(name: String, text: String) {
        csvToSave = text
        saveCsv.launch(name)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("PROSPERITY", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text("Option Data Downloader", style = MaterialTheme.typography.headlineMedium)
            Text("Kotak Neo • NIFTY / SENSEX • Historical + Live", style = MaterialTheme.typography.bodyMedium)

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. Kotak Neo connection", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(accessToken, { accessToken = it }, label = { Text("API access token / Consumer Key") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
                    OutlinedTextField(mobile, { mobile = it }, label = { Text("Registered mobile (+91...)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(ucc, { ucc = it }, label = { Text("UCC / Client code") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(totp, { totp = it }, label = { Text("Current 6-digit TOTP") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
                    OutlinedTextField(mpin, { mpin = it }, label = { Text("6-digit MPIN") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
                    Text("Credentials and session tokens are not written to GitHub or saved by this first version.", style = MaterialTheme.typography.bodySmall)
                    Button(
                        enabled = !busy && accessToken.isNotBlank() && mobile.isNotBlank() && ucc.isNotBlank() && totp.length == 6 && mpin.length == 6,
                        onClick = {
                            busy = true
                            status = "Authenticating with Kotak Neo..."
                            scope.launch {
                                try {
                                    val loggedIn = withContext(Dispatchers.IO) { api.login(accessToken.trim(), mobile.trim(), ucc.trim(), totp.trim(), mpin.trim()) }
                                    session = loggedIn
                                    totp = ""
                                    mpin = ""
                                    status = "Authenticated. Loading available expiries..."
                                    val exp = withContext(Dispatchers.IO) { api.expiries(loggedIn, accessToken.trim(), if (index == "NIFTY") "NIFTY" else "SENSEX", exchange()) }
                                    expiries = exp
                                    expiry = exp.firstOrNull().orEmpty()
                                    status = if (exp.isEmpty()) "Login succeeded, but no expiries were returned. Check the underlying/exchange and API permissions." else "Connected. Choose an expiry and load the option chain."
                                } catch (e: Exception) {
                                    status = "Connection failed: ${e.message ?: "Unknown error"}"
                                    session = null
                                } finally { busy = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (busy) "Please wait..." else "Connect to Kotak Neo") }
                    if (session != null) Text("Authenticated session active in this app session.", color = MaterialTheme.colorScheme.primary)
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("2. Option chain selection", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("NIFTY", "SENSEX").forEach { FilterChip(index == it, { index = it; expiries = emptyList(); contracts = emptyList(); expiry = "" }, label = { Text(it) }) }
                    }
                    Text("Strike range — strikes on EACH side of ATM")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(20, 30, 40).forEach { FilterChip(strikeRange == it, { strikeRange = it }, label = { Text("$it") }) }
                    }
                    Text("$strikeRange above + ATM + $strikeRange below = ${strikeRange * 2 + 1} strike prices")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("CE", "PE", "Both").forEach { FilterChip(side == it, { side = it }, label = { Text(it) }) }
                    }
                    Text("Expiry")
                    OutlinedButton(enabled = session != null && !busy, onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val current = session!!
                                val loaded = withContext(Dispatchers.IO) { api.expiries(current, accessToken.trim(), if (index == "NIFTY") "NIFTY" else "SENSEX", exchange()) }
                                expiries = loaded
                                expiry = loaded.firstOrNull().orEmpty()
                                status = "Loaded " + loaded.size + " expiry dates for " + index + "."
                            } catch (e: Exception) { status = "Expiry lookup failed: ${e.message}" }
                            finally { busy = false }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Refresh expiry list") }
                    if (expiries.isEmpty()) Text("Connect first to load available expiries.", style = MaterialTheme.typography.bodySmall)
                    else expiries.forEach { date -> FilterChip(expiry == date, { expiry = date }, label = { Text(date) }) }
                    Button(enabled = session != null && expiry.isNotBlank() && !busy, onClick = {
                        busy = true
                        status = "Fetching option chain..."
                        scope.launch {
                            try {
                                val raw = withContext(Dispatchers.IO) {
                                    api.optionChain(session!!, accessToken.trim(), if (index == "NIFTY") "NIFTY" else "SENSEX", exchange(), expiry, ((strikeRange * 2 + 10) / 10) * 10)
                                }
                                val atm = raw.firstOrNull { it.moneyness.equals("ATM", ignoreCase = true) }?.strike
                                    ?: raw.filter { it.strike > 0 }.map { it.strike }.distinct().sorted().let { list ->
                                        if (list.isEmpty()) 0.0 else list[list.size / 2]
                                    }
                                val strikes = raw.filter { it.strike > 0 }.map { it.strike }.distinct().sorted()
                                val atmIndex = strikes.indexOfFirst { it == atm }.let { found ->
                                    if (found >= 0) found else strikes.indices.minByOrNull { kotlin.math.abs(strikes[it] - atm) } ?: 0
                                }
                                val selectedStrikes = strikes.subList(
                                    (atmIndex - strikeRange).coerceAtLeast(0),
                                    (atmIndex + strikeRange + 1).coerceAtMost(strikes.size)
                                ).toSet()
                                contracts = raw.filter { it.strike in selectedStrikes && (side == "Both" || it.optionType == side) }
                                    .sortedWith(compareBy<OptionContract> { it.strike }.thenBy { it.optionType })
                                status = "Loaded ${contracts.size} option contracts. Verify ATM and strike coverage before relying on the result."
                            } catch (e: Exception) { status = "Option chain failed: ${e.message}" }
                            finally { busy = false }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Load option chain") }
                    if (contracts.isNotEmpty()) {
                        Text("Contracts returned: ${contracts.size}", style = MaterialTheme.typography.titleSmall)
                        contracts.take(12).forEach { c -> Text("${c.tradingSymbol}  |  ${c.optionType}  |  ${c.strike}  |  LTP ${c.ltp}") }
                        if (contracts.size > 12) Text("...and ${contracts.size - 12} more")
                        OutlinedButton(onClick = {
                            val csv = buildString {
                                appendLine("symbol,neoSymbol,optionType,strike,ltp,dayHigh,dayLow")
                                contracts.forEach { c -> appendLine(listOf(c.tradingSymbol,c.neoSymbol,c.optionType,c.strike.toString(),c.ltp.toString(),c.high.toString(),c.low.toString()).joinToString(",") { csvCell(it) }) }
                            }
                            startSaveCsv("prosperity_${index}_option_chain.csv", csv)
                        }, modifier = Modifier.fillMaxWidth()) { Text("Export option chain CSV") }
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("3. Live option prices", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
                        enabled = session != null && contracts.isNotEmpty(),
                        onClick = {
                            marketSocket?.close()
                            liveTicks = emptyMap()
                            liveHistory = emptyList()
                            val currentSession = session
                            if (currentSession != null) {
                                marketSocket = KotakMarketSocket(
                                    ucc = ucc.trim(),
                                    sessionSid = currentSession.sessionSid,
                                    feedUrl = currentSession.feedUrl,
                                    exchange = exchange(),
                                    contracts = contracts,
                                    onStatus = { message -> scope.launch { status = message } },
                                    onTick = { tick -> scope.launch { liveTicks = liveTicks + (tick.symbol to tick.ltp); liveHistory = (liveHistory + tick).takeLast(50000) } }
                                ).also { it.connect() }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Connect live option feed") }
                    OutlinedButton(
                        enabled = marketSocket != null,
                        onClick = { marketSocket?.close(); marketSocket = null; status = "Live feed disconnected." },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Disconnect live feed") }
                    liveTicks.entries.take(15).forEach { (symbol, ltp) -> Text("$symbol  ₹$ltp") }
                    if (liveHistory.isNotEmpty()) {
                        Text("Captured live ticks: ${liveHistory.size}")
                        OutlinedButton(onClick = {
                            val csv = buildString {
                                appendLine("symbol,token,ltp")
                                liveHistory.forEach { tick -> appendLine(listOf(tick.symbol, tick.token, tick.ltp.toString()).joinToString(",") { csvCell(it) }) }
                            }
                            startSaveCsv("prosperity_live_option_ticks.csv", csv)
                        }, modifier = Modifier.fillMaxWidth()) { Text("Export captured live ticks CSV") }
                    }
                    if (liveTicks.isEmpty()) Text("Live prices will appear here after the WebSocket authenticates and ticks arrive.", style = MaterialTheme.typography.bodySmall)
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("4. Historical candle download", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(fromDate, { fromDate = it }, label = { Text("From date (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(toDate, { toDate = it }, label = { Text("To date (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("1min", "3min", "5min", "10min", "15min", "30min", "60min", "D", "W").forEach { FilterChip(interval == it, { interval = it }, label = { Text(it) }) }
                    }
                    Text("Historical request is limited by Kotak's active-contract and interval/date rules.", style = MaterialTheme.typography.bodySmall)
                    Button(enabled = session != null && contracts.isNotEmpty() && !busy, onClick = {
                        busy = true
                        status = "Downloading historical candles..."
                        scope.launch {
                            try {
                                val selected = contracts
                                val result = withContext(Dispatchers.IO) {
                                    buildString {
                                        appendLine("symbol,neoSymbol,optionType,strike,timestamp,open,high,low,close,volume,oi")
                                        selected.forEachIndexed { i, c ->
                                            val candles = api.historical(session!!, accessToken.trim(), c.neoSymbol, fromDate.trim(), toDate.trim(), interval)
                                            for (j in 0 until candles.length()) {
                                                val row = candles.optJSONArray(j) ?: JSONArray()
                                                val values = (0 until row.length()).map { row.optString(it) }
                                                val padded = values + List((7 - values.size).coerceAtLeast(0)) { "" }
                                                appendLine((listOf(c.tradingSymbol,c.neoSymbol,c.optionType,c.strike.toString()) + padded.take(7)).joinToString(",") { csvCell(it) })
                                            }
                                            withContext(Dispatchers.Main) { progress = "${i + 1} / ${selected.size} contracts" }
                                        }
                                    }
                                }
                                status = "Historical download prepared. $progress"
                                startSaveCsv("prosperity_${index}_historical_${interval}.csv", result)
                            } catch (e: Exception) { status = "Historical download stopped: ${e.message}" }
                            finally { busy = false }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Download selected contracts' candles") }
                    if (progress.isNotBlank()) Text(progress)
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Connection / activity", style = MaterialTheme.typography.titleMedium)
                    Text(status)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            Text("Live ticks can be captured and exported to CSV during this session. Native XLSX export, persistent tick recording and background reconnection are not implemented yet. No orders are placed.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
