package com.prosperity.downloader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { ProsperityDownloaderScreen() } }
    }
}

@Composable
private fun ProsperityDownloaderScreen() {
    var index by remember { mutableStateOf("NIFTY") }
    var strikeRange by remember { mutableIntStateOf(20) }
    var side by remember { mutableStateOf("Both") }
    var expiry by remember { mutableStateOf("") }
    var fromDate by remember { mutableStateOf("") }
    var toDate by remember { mutableStateOf("") }
    var interval by remember { mutableStateOf("5 min") }
    var status by remember { mutableStateOf("Not connected — Kotak API integration is the next milestone.") }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("PROSPERITY", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text("Option Data Downloader", style = MaterialTheme.typography.headlineMedium)
            Text("Kotak Neo • Historical + Live • No order placement")
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Underlying", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("NIFTY", "SENSEX").forEach { FilterChip(index == it, { index = it }, label = { Text(it) }) }
                    }
                    Text("Strike range — each side of ATM", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(20, 30, 40).forEach { FilterChip(strikeRange == it, { strikeRange = it }, label = { Text("$it") }) }
                    }
                    Text("$strikeRange above + ATM + $strikeRange below = ${strikeRange * 2 + 1} strikes")
                    Text("Option type", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("CE", "PE", "Both").forEach { FilterChip(side == it, { side = it }, label = { Text(it) }) }
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Historical download", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(expiry, { expiry = it }, label = { Text("Expiry (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(fromDate, { fromDate = it }, label = { Text("From date (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(toDate, { toDate = it }, label = { Text("To date (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                    Text("Candle interval")
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("1 min", "3 min", "5 min", "15 min").forEach { FilterChip(interval == it, { interval = it }, label = { Text(it) }) }
                    }
                    Button(onClick = { status = "Selection captured. Historical Kotak API call is not implemented yet." }, modifier = Modifier.fillMaxWidth()) { Text("Prepare historical download") }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Live option data", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = { status = "Live feed will be enabled after authentication and WebSocket integration." }, modifier = Modifier.fillMaxWidth()) { Text("Connect live feed") }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Connection / activity", style = MaterialTheme.typography.titleMedium)
                    Text(status)
                }
            }
            Text("Data access depends on Kotak API permissions, contract availability and historical-data limits.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
