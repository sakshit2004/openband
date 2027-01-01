package com.openband.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openband.app.model.BackupCheck
import com.openband.app.model.BackupInfo
import com.openband.app.model.Backups
import com.openband.app.model.RestoreResult
import com.openband.app.model.SaveResult
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch

internal fun lastCopyText(lastMs: Long?, nowMs: Long, zone: ZoneId): String {
    if (lastMs == null) return "No copy made yet"
    val then = Instant.ofEpochMilli(lastMs).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(then, Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate())
    return when (days) {
        0L -> "Last copy today at ${clock(lastMs, zone)}"
        1L -> "Last copy yesterday at ${clock(lastMs, zone)}"
        else -> "Last copy $days days ago, ${then.show("d MMM yyyy")}"
    }
}

internal fun backupFileText(file: BackupInfo, zone: ZoneId): String {
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().show("d MMM yyyy")
    val first = file.firstSampleMs
    val last = file.lastSampleMs
    val range = if (first != null && last != null) "It holds recordings from ${day(first)} to ${day(last)}." else "It holds no heart rate."
    return "This copy was made on ${day(file.createdMs)}. $range"
}

/** null after a cancel, which needs no words. */
internal fun saveText(result: SaveResult): String? = when (result) {
    SaveResult.SAVED -> "The copy was saved."
    SaveResult.CANCELLED -> null
    SaveResult.FAILED -> "The copy could not be saved. Check that there is space, or try another place."
}

internal fun restoreText(result: RestoreResult): String = when (result) {
    RestoreResult.RESTORED -> "The copy was restored."
    RestoreResult.NOT_A_BACKUP -> "That file is not a backup from this app. Nothing was changed."
    RestoreResult.DAMAGED -> "That file is damaged and cannot be used. Nothing was changed."
    RestoreResult.FROM_NEWER_APP -> "That copy comes from a newer version of this app. Update the app, then try again. Nothing was changed."
    RestoreResult.NOT_ENOUGH_SPACE -> "There is not enough space on this phone. Nothing was changed."
    RestoreResult.FAILED -> "The copy could not be read. Nothing was changed."
}

@Composable
internal fun BackupRoute(backups: Backups, nowMs: Long, zone: ZoneId, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val last by backups.lastSavedMs.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<BackupInfo?>(null) }
    /** Set before the coroutine starts, so a double tap cannot open two pickers. */
    fun run(what: String, work: suspend () -> Unit) {
        if (busy != null) return
        busy = what
        message = null
        scope.launch { try { work() } finally { busy = null } }
    }
    BackupScreen(
        last, busy, message, chosen, nowMs, zone,
        onSave = { run("Saving a copy") { message = saveText(backups.save()) } },
        onChoose = {
            run("Checking the file") {
                when (val check = backups.choose()) {
                    null -> Unit
                    is BackupCheck.Good -> chosen = check.info
                    is BackupCheck.Bad -> message = restoreText(check.why)
                }
            }
        },
        onRestore = { chosen = null; run("Restoring the copy") { message = restoreText(backups.restoreChosen()) } },
        onKeep = { chosen = null },
        onBack = onBack,
    )
}

/**
 * @param busy what is running, such as "Saving a copy", or null
 * @param message how the last save or restore ended
 */
@Composable
internal fun BackupScreen(
    lastMs: Long?,
    busy: String?,
    message: String?,
    /** A file waiting for the person's yes. */
    chosen: BackupInfo?,
    nowMs: Long,
    zone: ZoneId,
    onSave: () -> Unit,
    onChoose: () -> Unit,
    onRestore: () -> Unit,
    onKeep: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.trend, Field.trendInk) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Glyph.BACK, "Back", onBack, Field.trendInk)
                Text("Backup", style = Type.strong)
            }
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                Text("Your recordings are only on this phone.", Modifier.semantics { heading() }, style = Type.headline)
                Text("If it is lost or reset, or the app is removed, they are gone. The band cannot send them again.", Modifier.padding(top = 10.dp), style = Type.lead)
                Text(lastCopyText(lastMs, nowMs, zone), Modifier.padding(top = 16.dp), style = Type.card)
                WideButton(busy ?: "Save a copy", onSave, if (busy == null) Field.trendInk else Field.trendRule, Color.White, Modifier.padding(top = 12.dp), enabled = busy == null)
            }
        }
        Column(Modifier.padding(horizontal = Gutter)) {
            if (message != null) Card(palette.panel, palette.ink, Modifier.padding(top = 20.dp)) { Text(message, style = Type.strong) }
            SectionTitle("Keep the file private", Modifier.padding(top = 28.dp))
            Text("It holds your health data: heart rate, nights, workouts and where they went, your journal, your chat with the assistant and what you entered about yourself. It is not encrypted, so anyone who gets it can read it. You choose where it goes, so pick somewhere only you can reach, and not only this phone.", Modifier.padding(top = 8.dp))
            SectionTitle("Restore a copy", Modifier.padding(top = 28.dp))
            Text("For a new phone, or after installing the app again. You see what the file holds before anything changes.", Modifier.padding(top = 8.dp))
            WideButton("Choose a file", onChoose, palette.panel, if (busy == null) palette.ink else palette.muted, Modifier.padding(top = 12.dp), enabled = busy == null)
        }
    }
    if (chosen != null) {
        AlertDialog(
            onDismissRequest = onKeep,
            title = { Text("Replace what is on this phone?", style = Type.section) },
            text = { Text(backupFileText(chosen, zone) + " Everything recorded on this phone now is removed and replaced by it. That cannot be undone, so save a copy first if you want to keep it.") },
            confirmButton = { TextButton(onRestore) { Text("Replace with this copy", color = palette.ink, style = Type.strong) } },
            dismissButton = { TextButton(onKeep) { Text("Keep what I have", color = palette.ink, style = Type.strong) } },
            containerColor = palette.surface,
        )
    }
}
