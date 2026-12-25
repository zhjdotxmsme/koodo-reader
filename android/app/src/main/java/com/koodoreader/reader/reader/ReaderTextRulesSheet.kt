package com.koodoreader.reader.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.engine.feature.TextRule
import com.koodoreader.engine.feature.TextRuleEngine
import com.koodoreader.engine.feature.TextRuleJson
import com.koodoreader.reader.shell.t

/**
 * Reader-local manager for text replacement / delete / highlight rules.
 * Persists via [onSave] with desktop-compatible JSON (`TextRuleJson`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderTextRulesSheet(
    rulesJson: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    bookKey: String? = null,
) {
    var rules by remember(rulesJson) {
        mutableStateOf(TextRuleJson.importRules(rulesJson).rules)
    }
    var ruleType by remember { mutableStateOf(TextRule.TYPE_REPLACE) }
    var pattern by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var isRegex by remember { mutableStateOf(false) }
    var perBookScope by remember(bookKey) { mutableStateOf(bookKey != null) }
    val palette = listOf("#ffe58f", "#b7f0b1", "#ffc7d9", "#bde0fe", "#e3d3ff")
    var colorHex by remember { mutableStateOf(palette[0]) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val ruleEngine = remember { TextRuleEngine() }
    val emptyPatternMsg = t("Pattern cannot be empty")
    val invalidRegexMsg = t("Invalid regular expression")
    val tooManyRulesMsg = t("Too many text rules (max 500)")
    val patternTooLongMsg = t("Pattern is too long (max 2000 chars)")
    val onlyThisBookLabel = t("Only this book")

    fun persist(next: List<TextRule>) {
        rules = next
        onSave(TextRuleJson.exportRules(next))
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                t("Text rules & highlights"),
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                t("Text rules hint"),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Add rule form
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val types = listOf(
                    TextRule.TYPE_REPLACE to t("Rule type replace"),
                    TextRule.TYPE_DELETE to t("Rule type delete"),
                    TextRule.TYPE_HIGHLIGHT to t("Rule type highlight"),
                )
                types.forEach { (key, label) ->
                    val selected = ruleType == key
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { ruleType = key }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            label,
                            fontSize = 13.sp,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            OutlinedTextField(
                value = pattern,
                onValueChange = { pattern = it; errorMsg = null },
                label = { Text(t("Match pattern")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (ruleType == TextRule.TYPE_REPLACE) {
                OutlinedTextField(
                    value = replacement,
                    onValueChange = { replacement = it },
                    label = { Text(t("Replacement")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (ruleType == TextRule.TYPE_HIGHLIGHT) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    palette.forEach { hex ->
                        val c = Color(android.graphics.Color.parseColor(hex))
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(c)
                                .border(
                                    width = if (colorHex == hex) 2.5.dp else 1.dp,
                                    color = if (colorHex == hex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .clickable { colorHex = hex },
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("Regex mode"), fontSize = 13.sp, modifier = Modifier.weight(1f))
                Switch(checked = isRegex, onCheckedChange = { isRegex = it; errorMsg = null })
            }
            if (bookKey != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(onlyThisBookLabel, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(checked = perBookScope, onCheckedChange = { perBookScope = it })
                }
            }
            if (errorMsg != null) {
                Text(errorMsg!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
            Button(
                onClick = {
                    when {
                        pattern.isBlank() -> errorMsg = emptyPatternMsg
                        rules.size >= MAX_UI_RULES -> errorMsg = tooManyRulesMsg
                        pattern.length > MAX_UI_PATTERN_LENGTH -> errorMsg = patternTooLongMsg
                        !ruleEngine.validate(pattern, isRegex) -> errorMsg = invalidRegexMsg
                        else -> {
                            val scopedToBook = perBookScope && bookKey != null
                            val rule = TextRule(
                                id = java.util.UUID.randomUUID().toString(),
                                pattern = pattern,
                                replacement = replacement,
                                enabled = true,
                                isRegex = isRegex,
                                type = ruleType,
                                scope = if (scopedToBook) TextRule.SCOPE_BOOK else TextRule.SCOPE_ALL,
                                bookKey = if (scopedToBook) bookKey else null,
                                highlightColor = if (ruleType == TextRule.TYPE_HIGHLIGHT) colorHex else null,
                            )
                            persist(rules + rule)
                            pattern = ""
                            replacement = ""
                            errorMsg = null
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Text(t("Add rule"))
            }

            Spacer(Modifier.height(6.dp))
            Text(
                "${t("Existing rules")} (${rules.size})",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (rules.isEmpty()) {
                Text(
                    t("No text rules yet"),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                // Simple column list (already inside verticalScroll parent)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    rules.forEach { r ->
                        val typeLabel = (when (r.type) {
                            TextRule.TYPE_HIGHLIGHT -> t("Rule type highlight")
                            TextRule.TYPE_DELETE -> t("Rule type delete")
                            else -> t("Rule type replace")
                        }) + if (r.scope == TextRule.SCOPE_BOOK) " · $onlyThisBookLabel" else ""
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Switch(
                                checked = r.enabled,
                                onCheckedChange = { en ->
                                    persist(rules.map { if (it.id == r.id) it.copy(enabled = en) else it })
                                },
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "[$typeLabel] ${r.pattern}" + when (r.type) {
                                        TextRule.TYPE_REPLACE -> " → ${r.replacement}"
                                        TextRule.TYPE_HIGHLIGHT -> " (${r.highlightColor.orEmpty()})"
                                        else -> ""
                                    },
                                    fontSize = 13.sp,
                                    maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(onClick = { persist(rules.filter { it.id != r.id }) }) {
                                Text(t("Delete"), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val MAX_UI_RULES = 500
private const val MAX_UI_PATTERN_LENGTH = 2000
