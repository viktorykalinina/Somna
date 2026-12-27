package app.somna.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.somna.R
import app.somna.data.SleepGuide
import app.somna.data.SleepRating

@get:StringRes
internal val SleepRating.label get() = when (this) {
    SleepRating.LOW -> R.string.rating_low
    SleepRating.NEAR_LOW -> R.string.rating_near_low
    SleepRating.RECOMMENDED -> R.string.rating_ok
    SleepRating.NEAR_HIGH -> R.string.rating_near_high
    SleepRating.HIGH -> R.string.rating_high
}

@Composable
internal fun SleepGuideInfo(guide: SleepGuide, fallback: Boolean, color: Color = Violet) {
    var open by remember { mutableStateOf(false) }
    val range = guide.recommended
    val outer = guide.extended
    val title = stringResource(R.string.rating_title)
    Row(Modifier.clickable(role = Role.Button, onClickLabel = title) { open = true }
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Info, null, tint = color, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(if (fallback) R.string.rating_default else R.string.rating_range,
            range.first, range.last), fontSize = 13.sp, lineHeight = 18.sp, color = color)
    }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (fallback) Text(stringResource(R.string.rating_age_missing))
                val palette = SleepColors.chart(Dark)
                listOf(
                    SleepRating.RECOMMENDED to stringResource(R.string.rating_recommended, range.first, range.last),
                    SleepRating.NEAR_LOW to stringResource(R.string.rating_possible, outer.first, outer.last),
                    SleepRating.HIGH to stringResource(R.string.rating_excess, outer.first, outer.last)
                ).forEach { (rating, text) ->
                    Row {
                        Box(Modifier.padding(top = 5.dp).size(10.dp).background(Color(palette[rating]), CircleShape))
                        Spacer(Modifier.width(10.dp))
                        Text(text)
                    }
                }
                Text(stringResource(R.string.rating_source))
                Text(stringResource(R.string.rating_age))
            }
        }, confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.journal_close)) } })
}
