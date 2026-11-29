package ais.tee.screenshots

import ais.tee.data.model.AiBrandMark
import ais.tee.ui.components.AiBrandIcon
import ais.tee.ui.components.brandMarkDrawable
import ais.tee.ui.theme.AisteeTheme
import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h850dp-xxhdpi")
class AiBrandIconsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun light() = gallery(false, "ai_brand_marks_light")
    @Test fun dark() = gallery(true, "ai_brand_marks_dark")

    private fun gallery(dark: Boolean, filename: String) {
        val marks = AiBrandMark.entries
        assertEquals(24, marks.count { brandMarkDrawable(it) != null })
        compose.setContent {
            AisteeTheme(darkTheme = dark) {
                Surface {
                    Column(
                        Modifier.fillMaxWidth().padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        marks.chunked(5).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                row.forEach { mark ->
                                    Column(Modifier.width(68.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        AiBrandIcon(mark, Modifier.size(28.dp), contentDescription = mark.name)
                                        Text(mark.name, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        marks.forEach { compose.onNodeWithContentDescription(it.name).assertIsDisplayed() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$filename.png")
    }
}
