package com.gisli.photoinbox

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals

class InboxUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun photo(name: String) = PhotoEntry(Uri.parse("file:///missing/$name"), name, 42, 0)

    // The accessibility action is present even before the thumbnail finishes decoding.
    private fun thumbnail(name: String) = rule.onNode(SemanticsMatcher("查看 $name") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == "查看 $name"
    })

    @Test fun tabsPreserveReceiverAndDigits() {
        var stops = 0
        val model = Receiver("192.168.255.254","001234",false,5,"正在接收",46)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.55f)) {
                InboxTheme { Inbox(model,Actions(toggle = { stops++ }), Library(emptyList())) }
            }
        }
        rule.onNodeWithTag("transferTab").assertIsSelected()
        rule.onNodeWithTag("ip", useUnmergedTree = true).assertTextEquals("192.168.255.254").assertIsDisplayed()
        rule.onNodeWithTag("pin").performScrollTo().assertTextEquals("001234").assertIsDisplayed()
        rule.onNodeWithTag("albumTab").performClick()
        rule.onNodeWithTag("albumTab").assertIsSelected()
        rule.onNodeWithTag("transferTab").assertTextContains("传输 · 46%")
        rule.onNodeWithText("还没有收到照片").assertIsDisplayed()
        rule.onNodeWithText("前往传输").performScrollTo().performClick()
        rule.onNodeWithTag("pin").performScrollTo().assertTextEquals("001234")
        rule.onNodeWithText("整批进度  46%").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertEquals(0,stops) }
    }

    @Test fun switchesFiltersAndOpensViewer() {
        val photos = listOf(photo("A.JPG"), photo("B.ARW"))
        var exported: PhotoEntry? = null
        rule.setContent {
            InboxTheme { Inbox(Receiver(), Actions(export = { exported = it }), Library(photos)) }
        }
        rule.onNodeWithTag("albumTab").performClick()
        rule.onNodeWithText("JPEG").performClick()
        thumbnail("A.JPG").assertIsDisplayed().performClick()
        rule.onNodeWithText("导出原图").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(photos.first(), exported) }
        rule.onNodeWithText("关闭").performClick()
        rule.onNodeWithText("JPEG").assertIsSelected()
        thumbnail("B.ARW").assertDoesNotExist()
    }

    @Test fun newPhotoArrivesWhileBrowsingAndBackReturnsToTransfer() {
        var receiver by mutableStateOf(Receiver(ip = "192.168.1.7", pin = "007021", progress = 12))
        var library by mutableStateOf(Library(emptyList()))
        rule.setContent { InboxTheme { Inbox(receiver, Actions(), library) } }
        rule.onNodeWithTag("albumTab").performClick()
        rule.onNodeWithText("还没有收到照片").assertIsDisplayed()
        rule.runOnIdle {
            library = Library(listOf(photo("DSC00001.JPG")))
            receiver = receiver.copy(count = 1, progress = 78)
        }
        rule.onNodeWithTag("transferTab").assertTextContains("传输 · 78%")
        thumbnail("DSC00001.JPG").assertIsDisplayed().performClick()
        rule.onNodeWithText("导出原图").assertIsDisplayed()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("albumTab").assertIsSelected()
        thumbnail("DSC00001.JPG").assertIsDisplayed()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("transferTab").assertIsSelected()
        rule.onNodeWithTag("pin").performScrollTo().assertTextEquals("007021")
        rule.onNodeWithText("78%", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun notificationClosesViewerAndFilterSurvivesTabChange() {
        var notification by mutableIntStateOf(0)
        val library = Library(listOf(photo("A.JPG"), photo("B.ARW")))
        rule.setContent { InboxTheme { Inbox(Receiver(), Actions(), library, notification) } }
        rule.onNodeWithTag("albumTab").performClick()
        rule.onNodeWithText("JPEG").performClick()
        thumbnail("A.JPG").performClick()
        rule.onNodeWithText("导出原图").assertIsDisplayed()
        rule.runOnIdle { notification++ }
        rule.onNodeWithTag("transferTab").assertIsSelected()
        rule.onNodeWithText("导出原图").assertDoesNotExist()
        rule.onNodeWithTag("albumTab").performClick()
        rule.onNodeWithText("JPEG").assertIsSelected()
        thumbnail("A.JPG").assertIsDisplayed()
        thumbnail("B.ARW").assertDoesNotExist()
    }

    @Test fun stoppingActiveTransferRequiresConfirmation() {
        var stops = 0
        val model = Receiver(ip = "192.168.1.7", pin = "001234", progress = -2)
        rule.setContent {
            InboxTheme { Inbox(model, Actions(toggle = { stops++ }), Library(emptyList())) }
        }
        rule.onNodeWithTag("toggle").performScrollTo().performClick()
        rule.onNodeWithText("继续接收").performClick()
        rule.runOnIdle { assertEquals(0, stops) }
        rule.onNodeWithTag("toggle").performClick()
        rule.onNodeWithText("立即停止").performClick()
        rule.runOnIdle { assertEquals(1, stops) }
    }
}
