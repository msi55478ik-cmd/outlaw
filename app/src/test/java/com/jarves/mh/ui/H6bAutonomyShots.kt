package com.jarves.mh.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.run.QueueBlocker
import com.jarves.mh.outlaw.run.ScheduleRepeat
import org.junit.Test
import org.robolectric.annotation.Config

/** H6b golden (fr light + fr dark): the « Autonomie » card — a poor 4G link, low battery, two schedules. */
abstract class H6bAutonomyShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun autonomyCard() {
        compose.setContent {
            ScreenshotFrame(dark) {
                androidx.compose.foundation.layout.Box(Modifier.padding(16.dp)) {
                    OutlawAutonomyCard(
                        OutlawAutonomyUi(
                            visible = true,
                            power = QueueBlocker.BATTERY_LOW,
                            schedules = listOf(
                                OutlawScheduleRow("a", "Lancer les tests", ScheduleRepeat.WEEKDAYS, 1L, true),
                                OutlawScheduleRow("b", "Mettre à jour les dépendances", ScheduleRepeat.WEEKLY, 2L, true),
                            ),
                            formatTime = { if (it == 1L) "lun. 07:00" else "dim. 03:00" },
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_h6b_autonomy_card.png")
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class H6bAutonomyShotsFrLight : H6bAutonomyShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class H6bAutonomyShotsFrDark : H6bAutonomyShots("fr_dark", true)
