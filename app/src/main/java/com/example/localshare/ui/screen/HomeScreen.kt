package com.example.localshare.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.localshare.data.session.AppThemeMode
import com.example.localshare.ui.LocalShareViewModel

@Composable
fun HomeScreen(
    vm: LocalShareViewModel,
    onHost: () -> Unit,
    onJoin: () -> Unit
) {
    val sessionName by vm.sessionName.collectAsStateWithLifecycleSafe()
    val locked by vm.nameLocked.collectAsStateWithLifecycleSafe()
    val themeMode by vm.themeMode.collectAsStateWithLifecycleSafe()

    var inputName by remember { mutableStateOf("") }

    LaunchedEffect(sessionName) {
        if (sessionName.isNotBlank()) inputName = sessionName
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "LocalShare",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Offline hotspot file + chat sharing",
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)
        )

        ThemeSelector(
            selected = themeMode,
            onSelected = vm::setThemeMode,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
        )

        OutlinedTextField(
            value = inputName,
            onValueChange = { if (!locked) inputName = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = !locked,
            label = { Text(if (locked) "Name locked for this session" else "Enter your name") }
        )

        Button(
            onClick = { vm.lockSessionName(inputName) },
            enabled = !locked,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
        ) {
            Text(if (locked) "Name Locked" else "Lock Name")
        }

        Button(
            onClick = onHost,
            enabled = locked,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp)
        ) {
            Text("Host")
        }

        Button(
            onClick = onJoin,
            enabled = locked,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
        ) {
            Text("Join")
        }
    }
}

@Composable
private fun ThemeSelector(
    selected: AppThemeMode,
    onSelected: (AppThemeMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Appearance", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ThemeButton(
                    label = "System",
                    selected = selected == AppThemeMode.SYSTEM,
                    onClick = { onSelected(AppThemeMode.SYSTEM) },
                    modifier = Modifier.weight(1f)
                )
                ThemeButton(
                    label = "Light",
                    selected = selected == AppThemeMode.LIGHT,
                    onClick = { onSelected(AppThemeMode.LIGHT) },
                    modifier = Modifier.weight(1f)
                )
                ThemeButton(
                    label = "Dark",
                    selected = selected == AppThemeMode.DARK,
                    onClick = { onSelected(AppThemeMode.DARK) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ThemeButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        )
    ) {
        TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            Text(label)
        }
    }
}
