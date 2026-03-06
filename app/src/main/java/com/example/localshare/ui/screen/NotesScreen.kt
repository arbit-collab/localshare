package com.example.localshare.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.localshare.ui.LocalShareViewModel

@Composable
fun NotesScreen(
    vm: LocalShareViewModel,
    onBack: () -> Unit
) {
    val notes by vm.notes.collectAsStateWithLifecycleSafe()
    val sessionName by vm.sessionName.collectAsStateWithLifecycleSafe()

    var jsonText by rememberSaveable {
        mutableStateOf(
            """
            {
              "title": "note",
              "body": "hello"
            }
            """.trimIndent()
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onBack) { Text("Back") }
            Button(onClick = { vm.sendNote(jsonText = jsonText.trim()) }) {
                Text("Send Note JSON")
            }
        }

        OutlinedTextField(
            value = sessionName,
            onValueChange = {},
            modifier = Modifier.fillMaxWidth(),
            readOnly = true,
            label = { Text("Session name") }
        )

        OutlinedTextField(
            value = jsonText,
            onValueChange = { jsonText = it },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            label = { Text("JSON note") }
        )

        Text("Notes feed")
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(notes, key = { it.id }) { note ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("${note.sender} - room ${note.roomId}")
                        Text(note.json)
                    }
                }
            }
        }
    }
}
