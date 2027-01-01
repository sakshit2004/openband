package com.openband.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.openband.app.model.BandState
import com.openband.app.model.BlockReason
import com.openband.app.model.Place
import com.openband.app.model.UserProfile

@Composable
internal fun Demo(opening: Opening = Opening(), day: DemoDay = DemoDay.TYPICAL, state: BandState = BandState.Connected("Demo", 64, true), profile: UserProfile = UserProfile(birthYear = 1990), haptics: DemoHaptics? = DemoHaptics(), canRing: Boolean = true, oddNight: Boolean = false, log: DemoLog? = DemoLog(), backups: DemoBackups? = DemoBackups(), corrections: DemoCorrections? = DemoCorrections(), nap: Boolean = false, measurements: DemoMeasurements? = DemoMeasurements(), assistant: DemoAssistant? = DemoAssistant(), voice: DemoVoice? = DemoVoice(), insights: DemoInsights? = null, imports: DemoImports? = DemoImports(), lifts: DemoStrength? = DemoStrength(), steps: DemoSteps? = DemoSteps(), plans: DemoPlans? = DemoPlans(), reminders: DemoReminders? = DemoReminders(), widget: DemoWidget? = DemoWidget(), routes: DemoRoutes? = DemoRoutes(), links: DemoLinks? = DemoLinks(), export: DemoExport? = DemoExport(), foods: DemoFood? = DemoFood(), medicines: DemoMedicines? = DemoMedicines(), cycle: DemoCycle? = DemoCycle(), training: DemoTraining? = DemoTraining(), goTo: Place? = null, onWentTo: () -> Unit = {}, store: DemoStore = DemoStore(day, profile, oddNight, nap)) =
    OpenBandApp(DemoBand(state), store, DemoEngine(), {}, {}, haptics, { canRing }, {}, null, {}, log, backups, corrections, measurements, assistant, voice, insights, imports, imports, lifts, steps, plans, reminders, widget, goTo, onWentTo, routes, routes, links, export, foods, medicines, cycle, training, opening.copy(news = opening.news ?: false, sendsRead = opening.sendsRead ?: SENDS.size), demoZone, { demoNow })

private const val PHONE = "spec:width=360dp,height=840dp"

@Preview(name = "Today, sample data", device = PHONE) @Composable private fun TodayPreview() = Demo()
@Preview(name = "Today, part of the night missing, sample data", device = PHONE) @Composable private fun PatchyPreview() = Demo(day = DemoDay.PATCHY_NIGHT)
@Preview(name = "First day, sample data", device = PHONE) @Composable private fun FirstPreview() = Demo(day = DemoDay.FIRST, profile = UserProfile())
@Preview(name = "Live, sample data", device = PHONE) @Composable private fun LivePreview() = Demo(Opening(live = true))
@Preview(name = "Sleep, sample data", device = PHONE) @Composable private fun SleepPreview() = Demo(Opening(Tab.SLEEP))
@Preview(name = "Strain, sample data", device = PHONE) @Composable private fun StrainPreview() = Demo(Opening(Tab.STRAIN))
@Preview(name = "Trends, sample data", device = PHONE) @Composable private fun TrendsPreview() = Demo(Opening(page = Page.TRENDS))
@Preview(name = "Bluetooth off", device = PHONE) @Composable private fun SetupPreview() = Demo(state = BandState.Blocked(BlockReason.BLUETOOTH_OFF))
@Preview(name = "Alarm, sample data", device = PHONE) @Composable private fun AlarmPreview() = Demo(Opening(alarm = true))
@Preview(name = "Health monitor, sample data", device = PHONE) @Composable private fun HealthPreview() = Demo(Opening(page = Page.HEALTH))
@Preview(name = "Backup, sample data", device = PHONE) @Composable private fun BackupPreview() = Demo(Opening(page = Page.BACKUP))
