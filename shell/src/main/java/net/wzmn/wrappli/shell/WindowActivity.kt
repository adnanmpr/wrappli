package net.wzmn.wrappli.shell

/**
 * A new window that the site opened on its own address (`target="_blank"`, `window.open`): the
 * same app screen, stacked over the one that opened it. Its address comes in [MainActivity.EXTRA_WINDOW_URL].
 * Back past its first page closes it (with Android's back animation between screens).
 */
open class WindowActivity : MainActivity()
