package com.koda.dev.feature.chat.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.koda.dev.core.agent.AskUserAnswer
import com.koda.dev.core.agent.AskUserOption
import com.koda.dev.core.agent.PendingQuestionCall
import com.koda.dev.core.ui.material.expressiveClickable

/**
 * Structured agent question (the ask_user tool): tappable options plus an optional
 * free-text "Type your answer" row. Dismissing the sheet (swipe/back) resolves the
 * question as [AskUserAnswer.Dismissed] so the agent never hangs waiting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskUserSheet(
    call: PendingQuestionCall,
    onAnswer: (AskUserAnswer) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedOptionId by remember(call.id) { mutableStateOf<String?>(null) }
    var customMode by remember(call.id) { mutableStateOf(false) }
    var customText by remember(call.id) { mutableStateOf("") }
    val selectedOption = call.options.firstOrNull { it.id == selectedOptionId }
    val canSubmit = if (customMode) customText.isNotBlank() else selectedOption != null

    // Fully expanded on open + scrollable content: with 4 options + the custom
    // text field expanded, the submit button must never start off-screen (E2E finding).
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Default.HelpOutline,
                        contentDescription = null,
                        modifier = Modifier.padding(8.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Text(
                    text = "Koda Dev needs your input",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = call.question,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            call.options.forEach { option ->
                AskOptionRow(
                    selected = !customMode && selectedOptionId == option.id,
                    label = option.label,
                    description = option.description,
                    onClick = {
                        customMode = false
                        selectedOptionId = option.id
                    }
                )
            }

            if (call.allowCustom) {
                AskOptionRow(
                    selected = customMode,
                    label = "Type your answer",
                    description = "Write a custom reply",
                    onClick = { customMode = true }
                )
                if (customMode) {
                    OutlinedTextField(
                        value = customText,
                        onValueChange = { customText = it },
                        placeholder = { Text("Type your answer…") },
                        supportingText = { Text("Don't enter passwords or API keys") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                }
            }

            Button(
                onClick = {
                    if (customMode) {
                        onAnswer(AskUserAnswer.Custom(customText.trim()))
                    } else if (selectedOption != null) {
                        onAnswer(AskUserAnswer.OptionChosen(selectedOption.id, selectedOption.label))
                    }
                },
                enabled = canSubmit,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Submit answer")
            }
        }
    }
}

@Composable
private fun AskOptionRow(
    selected: Boolean,
    label: String,
    description: String?,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .expressiveClickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            1.dp,
            if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RadioButton(selected = selected, onClick = null)
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (!description.isNullOrBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
