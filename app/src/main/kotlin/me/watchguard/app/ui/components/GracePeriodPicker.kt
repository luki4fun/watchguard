package me.watchguard.app.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

data class GracePeriodOption(val label: String, val ms: Long)

val gracePeriodOptions = listOf(
    GracePeriodOption("3 seconds", 3_000L),
    GracePeriodOption("5 seconds", 5_000L),
    GracePeriodOption("10 seconds", 10_000L),
    GracePeriodOption("15 seconds", 15_000L),
    GracePeriodOption("30 seconds", 30_000L),
    GracePeriodOption("60 seconds", 60_000L),
    GracePeriodOption("2 minutes", 120_000L),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GracePeriodPicker(
    currentMs: Long,
    onSelected: (Long) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = gracePeriodOptions.find { it.ms == currentMs }?.label
        ?: "${currentMs / 1000}s"

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = currentLabel,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text("Grace Period") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            gracePeriodOptions.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = {
                        onSelected(option.ms)
                        expanded = false
                    },
                )
            }
        }
    }
}
