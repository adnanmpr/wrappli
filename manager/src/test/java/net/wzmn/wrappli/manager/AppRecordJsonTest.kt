package net.wzmn.wrappli.manager

import net.wzmn.wrappli.webmanifest.Json
import net.wzmn.wrappli.webmanifest.LinkHandler
import net.wzmn.wrappli.webmanifest.LinkPattern
import net.wzmn.wrappli.webmanifest.PlainHttp
import net.wzmn.wrappli.webmanifest.UserAgents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An app's record is what the backup holds of its settings: every field must be written and read
 * back. A new setting added to [AppRecord] but not to the record's file fails here.
 */
class AppRecordJsonTest {
    /** Every field set to something other than its default. */
    private val full = AppRecord(
        packageName = "net.wzmn.wrappli.com.example.habcdef", label = "Example", startUrl = "https://example.com/start",
        scope = "https://example.com/", display = "fullscreen", themeColor = 0xff112233.toInt(), backgroundColor = 0xff445566.toInt(),
        iconMaskable = true, iconBackground = 0xff778899.toInt(), iconShape = IconShape.CIRCLE, iconScale = 1.5f,
        iconCutout = IconCutout.AUTO, iconTint = 0xffaabbcc.toInt(), iconTintMode = IconTintMode.MULTIPLY,
        menuStyle = MenuStyle.NONE, desktop = true, plainHttp = PlainHttp.LOCAL, userAgentMode = UserAgents.MODE_CUSTOM,
        userAgentCustom = "Agent/1", blockedPermissions = setOf("camera", "location"), theme = "dark", darkenSites = true,
        backgroundPlay = true, pictureInPicture = true, videoTurn = VideoTurn.TILT, fullScreen = true, safeBrowsing = true, keepNavigationBar = true, readerAlways = true, readerLinks = false, tvLinks = false, clearOnOpen = true, otherSitesBrowser = true, otherSubdomains = true, linkExceptions = listOf(net.wzmn.wrappli.webmanifest.LinkException("*.example.com", true)), siteFiles = listOf(net.wzmn.wrappli.webmanifest.FileHandler("https://example.com/open", "image/psd", listOf("psd"), true)), openFiles = listOf("psd"), incognito = true, passkeys = true, passwords = true, passwordsAuto = true, autoRefresh = true, autoRefreshEvery = 300, autoRefreshBackground = true, autoRefreshSaver = true, autoRefreshHidden = true, headerTap = true, cameraSpace = CameraSpace.PAGE, cameraSpaceTall = true, appLock = true, appLockAfter = 60, language = "de", headerShown = false, showAddress = true,
        pullAction = PullAction.READER, pullOn = false, blockAds = false,
        linkHandlers = listOf(LinkHandler("tg", "https://example.com/?l=%s")), extraHosts = listOf("ex.am"),
        linkPatterns = listOf(LinkPattern("tg://resolve?domain={}", "https://ex.am/{}")),
        versionCode = 7, needsMetadata = true, site = SiteSnapshot("Site", "https://example.com/i.png", 0xff010203.toInt(), 0xff040506.toInt()),
        templateVersion = "abc", notesSeen = 37, overrides = setOf(Field.COLOR), createdAt = 1000, updatedAt = 2000,
    )

    @Test fun everyFieldSurvivesTheFile() {
        val back = AppStore.fromJson(Json.parseObject(Json.write(AppStore.toJson(full))))
        assertEquals(full, back)
    }

    @Test fun fullScreenFromBeforeKeepsTheRoundButton() {
        // Before the menu and the system bars were separate, full screen always had the round button.
        val old = AppStore.toJson(full.copy(fullScreen = true, headerShown = true, headerTap = true)) - "screen2"
        val back = AppStore.fromJson(Json.parseObject(Json.write(old)))
        assertEquals(false, back.headerShown)
        assertEquals(false, back.headerTap)
        val now = AppStore.fromJson(Json.parseObject(Json.write(AppStore.toJson(full.copy(fullScreen = true, headerShown = true)))))
        assertEquals(true, now.headerShown)
    }

    @Test fun everyFieldIsWritten() {
        val keys = AppStore.toJson(full).keys
        val fields = AppRecord::class.java.declaredFields.map { it.name }.filter { !it.startsWith("$") }
        for (f in fields) assertTrue("AppRecord.$f is not written to the record's file (nor the backup)", f in keys)
    }
}
