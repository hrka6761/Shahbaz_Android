package ir.hrka.shahbaz.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Measures the real dashboard rows, including wrapping, retained values and font scaling. */
@RunWith(AndroidJUnit4::class)
class InstrumentCardSizingTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun environmentAndAltitudeCardsHaveEqualStableSizesAcrossBothRows() {
        verifyStableGroupSizes(
            columns = 3,
            titles = listOf(
                "Temperature",
                "Humidity",
                "Pressure",
                "Altitude above sea level",
                "Altitude from starting point",
                "Target altitude",
            ),
        )
    }

    @Test
    fun distanceCardsHaveEqualStableSizesAcrossBothRows() {
        verifyStableGroupSizes(
            columns = 2,
            titles = listOf(
                "Ground clearance",
                "Obstacle above",
                "Front-left obstacle",
                "Front-right obstacle",
            ),
        )
    }

    private fun verifyStableGroupSizes(columns: Int, titles: List<String>) {
        var layout by mutableStateOf(LayoutCase(280f, 1f, LayoutDirection.Ltr))
        var retainedValues by mutableStateOf(false)
        val initialValues = listOf("—", "12.3", "Last: 123456789 mm", "+5.0 m", "1013.3 hPa", "25 m")

        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, layout.fontScale),
                LocalLayoutDirection provides layout.direction,
            ) {
                MaterialTheme {
                    Column(
                        modifier = Modifier
                            .width(layout.widthDp.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        titles.mapIndexed { index, title ->
                            InstrumentReadout(
                                id = "instrument-$index",
                                title = title,
                                icon = Icons.Rounded.DeviceThermostat,
                                primaryValue = if (retainedValues) RetainedValue else initialValues[index],
                                status = when {
                                    retainedValues -> InstrumentStatusKind.NO_RESPONSE
                                    index == 0 -> InstrumentStatusKind.NOT_PRESENT
                                    else -> InstrumentStatusKind.LIVE
                                },
                            )
                        }.chunked(columns).forEach { InstrumentRow(it) }
                    }
                }
            }
        }

        listOf(
            LayoutCase(280f, 1f, LayoutDirection.Ltr),
            LayoutCase(360f, 1f, LayoutDirection.Ltr),
            LayoutCase(280f, 2f, LayoutDirection.Rtl),
        ).forEach { testLayout ->
            composeRule.runOnIdle {
                layout = testLayout
                retainedValues = false
            }
            val initialBounds = cardBounds(titles)
            assertUniformDimensions(initialBounds)

            composeRule.runOnIdle { retainedValues = true }
            val retainedBounds = cardBounds(titles)
            assertUniformDimensions(retainedBounds)
            initialBounds.zip(retainedBounds).forEach { (before, after) ->
                assertSameDimensions(before, after)
            }
            // Ellipsizing visual text must not shorten the spoken sensor value.
            composeRule.onAllNodes(hasContentDescription(RetainedValue, substring = true))
                .assertCountEquals(titles.size)
        }
    }

    private fun cardBounds(titles: List<String>): List<DpRect> = titles.map { title ->
        composeRule.onNodeWithContentDescription(title, substring = true)
            .getUnclippedBoundsInRoot()
    }

    private fun assertUniformDimensions(bounds: List<DpRect>) {
        assertTrue(
            "Cards must occupy positive space",
            bounds.all { it.right > it.left && it.bottom > it.top },
        )
        bounds.drop(1).forEach { assertSameDimensions(bounds.first(), it) }
    }

    private fun assertSameDimensions(expected: DpRect, actual: DpRect) {
        // Equal-weight columns may differ by one physical pixel after integer allocation.
        val onePixelDp = 1f / composeRule.density.density + 0.001f
        assertEquals(
            "Card widths",
            (expected.right - expected.left).value,
            (actual.right - actual.left).value,
            onePixelDp,
        )
        assertEquals(
            "Card heights",
            (expected.bottom - expected.top).value,
            (actual.bottom - actual.top).value,
            onePixelDp,
        )
    }

    private data class LayoutCase(
        val widthDp: Float,
        val fontScale: Float,
        val direction: LayoutDirection,
    )

    private companion object {
        const val RetainedValue = "Last: -123456.789 m"
    }
}
