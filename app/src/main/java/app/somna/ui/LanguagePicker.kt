package app.somna.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.somna.Appearance
import app.somna.Language
import app.somna.R
import java.util.Locale

@Composable
internal fun LanguagePicker() {
    val selected = Appearance.language()
    val display = Locale.forLanguageTag(stringResource(R.string.format_language))
    val title = stringResource(R.string.appearance_language)
    val system = stringResource(R.string.language_system)
    var open by rememberSaveable { mutableStateOf(false) }

    Row(Modifier.fillMaxWidth().clip(Shape).background(PanelColor)
        .clickable(role = Role.Button) { open = true }.padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Token(Icons.Rounded.Language)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Hint(if (selected == Language.SYSTEM) "$system · ${Language.fromTag(display.language).nativeName}"
                else selected.nativeName, color = Violet)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
    }
    if (!open) return
    var query by rememberSaveable { mutableStateOf("") }
    val choices = remember(query, display, system) {
        Language.entries.filter { it.matches(query, display, system) }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.language_search)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) })
                Spacer(Modifier.height(8.dp))
                if (choices.isEmpty()) Hint(stringResource(R.string.language_empty))
                key(query) {
                    Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                        choices.forEach { choice ->
                            val checked = selected == choice
                            val name = if (choice == Language.SYSTEM) system else choice.nativeName
                            val detail = if (choice == Language.SYSTEM) null else choice.translatedName(display)
                            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(ButtonShape)
                                .selectable(checked, role = Role.RadioButton) {
                                    open = false
                                    if (!checked) Appearance.setLanguage(choice)
                                }.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    if (detail != null && !name.equals(detail, true)) Hint(detail)
                                }
                                RadioButton(checked, onClick = null)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.journal_cancel)) } }
    )
}
