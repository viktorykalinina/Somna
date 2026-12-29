package app.somna.ui

import android.icu.text.TimeZoneNames
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.somna.R
import app.somna.data.day
import app.somna.data.local
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Empty during a DST gap. Never silently move the clock or discard the second occurrence. */
internal fun LocalDateTime.flightInstants(zone: ZoneId): List<Long> =
    zone.rules.getValidOffsets(this).map { toInstant(it).toEpochMilli() }

internal fun flightZone(id: String?, fallback: ZoneId): ZoneId =
    id?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: fallback

internal fun ZoneOffset.utcLabel() = "UTC" + if (totalSeconds == 0) "+00:00" else id

internal data class FlightZone(val id: String, val city: String, val offset: ZoneOffset) {
    fun matches(query: String): Boolean {
        val key = query.trim().replace('_', ' ').replace('−', '-')
        if (key.isEmpty()) return true
        val value = key.uppercase(Locale.ROOT).removePrefix("UTC").removePrefix("GMT").trim()
        if (value.isEmpty()) return offset.totalSeconds == 0
        val sign = if (value.startsWith("-")) "-" else "+"
        val digits = value.removePrefix(sign).replace(":", "")
        // The sign in an Etc/GMT id is reversed. Numeric searches must compare actual offsets.
        if (digits.isEmpty() || !digits.all(Char::isDigit)) {
            return city.contains(key, true) || id.replace('_', ' ').contains(key, true)
        }
        val padded = if (digits.length == 1 || digits.length == 3) "0$digits" else digits
        return offset.utcLabel().removePrefix("UTC").replace(":", "").startsWith(sign + padded)
    }
}

@Composable
internal fun BoundaryZone(millis: Long, zone: ZoneId, change: (Long, ZoneId) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val language = stringResource(R.string.format_language)
    val city = remember(language, zone) {
        TimeZoneNames.getInstance(Locale.forLanguageTag(language)).getExemplarLocationName(zone.id) ?: zone.id
    }
    Row(Modifier.fillMaxWidth().clip(ButtonShape).clickable(role = Role.Button) { open = true }
        .heightIn(min = 42.dp).padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Public, stringResource(R.string.flight_zone), Modifier.size(17.dp), tint = Violet)
        Hint(city, Modifier.weight(1f).padding(horizontal = 6.dp), color = Violet)
        Hint(millis.local(zone).offset.utcLabel())
        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp), tint = Violet)
    }
    if (open) FlightPicker(millis, zone, language, { open = false }) { time, target ->
        open = false
        change(time, target)
    }
}

@Composable
private fun FlightPicker(
    millis: Long, zone: ZoneId, language: String, dismiss: () -> Unit, change: (Long, ZoneId) -> Unit
) {
    val device = ZoneId.systemDefault()
    var query by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = rememberLazyListState()
    val places by produceState<List<FlightZone>?>(null, millis, language, device) {
        value = withContext(Dispatchers.Default) {
            val names = TimeZoneNames.getInstance(Locale.forLanguageTag(language))
            val instant = Instant.ofEpochMilli(millis)
            (ZoneId.getAvailableZoneIds() + device.id + zone.id + "UTC").map { id ->
                ensureActive()
                FlightZone(id, names.getExemplarLocationName(id) ?: id, ZoneId.of(id).rules.getOffset(instant))
            }.sortedWith(compareBy<FlightZone>({ it.id != device.id }, { it.id != zone.id }, { it.city }))
        }
    }
    val results = remember(query, places) { places?.filter { it.matches(query) }.orEmpty() }
    LaunchedEffect(query) { scroll.scrollToItem(0) }
    val choice = target
    if (choice != null) {
        val selected = ZoneId.of(choice)
        val wall = millis.local(zone).toLocalDateTime()
        val options = wall.flightInstants(selected)
        AlertDialog(onDismissRequest = { target = null },
            title = { Text(places?.find { it.id == choice }?.city ?: choice) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlightOption(R.string.flight_instant, millis, selected) { change(millis, selected) }
                    if (options.isEmpty()) Hint(stringResource(R.string.flight_gap), color = Red)
                    if (options.size == 2) Hint(stringResource(R.string.flight_fold))
                    options.filter { it != millis }.forEach { adjusted ->
                        FlightOption(R.string.flight_wall, adjusted, selected) { change(adjusted, selected) }
                    }
                }
            },
            confirmButton = { TextButton({ target = null }) { Text(stringResource(R.string.journal_back)) } },
            dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.journal_cancel)) } })
        return
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(14.dp).widthIn(max = 420.dp).fillMaxWidth().heightIn(max = 570.dp),
            shape = Shape, color = PanelColor) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Section(stringResource(R.string.flight_zone), Modifier.weight(1f))
                    IconButton(dismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.journal_cancel)) }
                }
                OutlinedTextField(query, { query = it }, singleLine = true, shape = ButtonShape,
                    label = { Text(stringResource(R.string.flight_search)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                if (places == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (results.isEmpty()) Hint(stringResource(R.string.flight_empty))
                LazyColumn(Modifier.weight(1f), state = scroll) {
                    items(results, key = { it.id }) { result ->
                        val current = result.id == zone.id
                        Row(Modifier.fillMaxWidth().clip(ButtonShape)
                            .background(if (current) Mist else PanelColor)
                            .clickable(role = Role.Button) { target = result.id }
                            .padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 6.dp)) {
                                Text(result.city, fontWeight = FontWeight.SemiBold)
                                Hint(if (result.id == device.id) stringResource(R.string.flight_phone) else result.id)
                            }
                            Hint(result.offset.utcLabel(), color = Violet)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FlightOption(label: Int, millis: Long, zone: ZoneId, choose: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(ButtonShape).background(Mist)
        .clickable(role = Role.Button, onClick = choose).padding(12.dp)) {
        Text(stringResource(label), color = Violet, fontWeight = FontWeight.SemiBold)
        Text(millis.day(zone).fmt("d MMM yyyy") + " · " + millis.clock(zone) +
            " · " + millis.local(zone).offset.utcLabel(), color = Ink)
    }
}

@Composable
internal fun AmbiguousTime(
    local: LocalDateTime, zone: ZoneId, dismiss: () -> Unit, choose: (Long) -> Unit
) {
    val options = local.flightInstants(zone)
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.flight_zone)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint(stringResource(if (options.isEmpty()) R.string.flight_gap else R.string.flight_fold))
                options.forEach { millis ->
                    FlightOption(R.string.flight_wall, millis, zone) { choose(millis) }
                }
            }
        },
        confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.journal_back)) } })
}
