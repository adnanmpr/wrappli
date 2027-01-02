package net.wzmn.wrappli.manager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfUpdateTest {
    @Test fun versionsCompareByNumber() {
        assertTrue(SelfUpdate.newer("0.1.10", "0.1.9"))
        assertTrue(SelfUpdate.newer("0.2", "0.1.10"))
        assertTrue(SelfUpdate.newer("1.0.1", "1.0"))
        assertFalse(SelfUpdate.newer("0.1.10", "0.1.10"))
        assertFalse(SelfUpdate.newer("0.1.9", "0.1.10"))
        assertFalse(SelfUpdate.newer("1.0", "1.0.0"))
    }

    @Test fun aReleaseComesAfterItsPreReleases() {
        assertTrue(SelfUpdate.newer("0.1.12", "0.1.12-beta.1"))
        assertFalse(SelfUpdate.newer("0.1.12-beta.1", "0.1.12"))
        assertTrue(SelfUpdate.newer("0.1.12-beta.2", "0.1.12-beta.1"))
        assertFalse(SelfUpdate.newer("0.1.12-beta.1", "0.1.12-beta.1"))
        assertTrue(SelfUpdate.newer("0.1.12-beta.1", "0.1.11"))
        assertFalse(SelfUpdate.newer("0.1.11", "0.1.12-beta.1"))
    }

    @Test fun storesTellAboutUpdatesThemselves() {
        assertTrue(SelfUpdate.isStore("dev.imranr.obtainium"))
        assertTrue(SelfUpdate.isStore("dev.imranr.obtainium.fdroid"))
        assertTrue(SelfUpdate.isStore("org.fdroid.fdroid"))
        assertFalse(SelfUpdate.isStore("com.android.packageinstaller"))
        assertFalse(SelfUpdate.isStore("org.fdroidish.app"))
        assertFalse(SelfUpdate.isStore(null))
    }

    @Test fun onlyFDroidUsersAreAsked() {
        assertTrue(SelfUpdate.isFDroid("org.fdroid.fdroid"))
        assertTrue(SelfUpdate.isFDroid("org.fdroid.basic"))
        assertTrue(SelfUpdate.isFDroid("com.looker.droidify"))
        assertFalse(SelfUpdate.isFDroid("dev.imranr.obtainium"))
        assertFalse(SelfUpdate.isFDroid("com.android.packageinstaller"))
        assertFalse(SelfUpdate.isFDroid(null))
    }
}
