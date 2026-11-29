package neth.iecal.curbox.hardcoded

/*
 * Browser screens, by activity class. Browsers built on the same engine share these names,
 * so they cover Chrome, Brave, Vivaldi and other Chromium browsers, and Firefox and its forks.
 */

/** The full browser window, with the address bar and tabs. Also used to tell a browser apart. */
val FULL_BROWSER_ACTIVITIES = setOf(
    "org.chromium.chrome.browser.ChromeTabbedActivity",
    "org.chromium.chrome.browser.ChromeTabbedActivity2",
    "org.mozilla.fenix.HomeActivity",
)

/** Quick windows another app opens, for example to sign in (Custom Tabs). */
val QUICK_TAB_ACTIVITIES = setOf(
    "org.chromium.chrome.browser.customtabs.CustomTabActivity",
    "org.chromium.chrome.browser.customtabs.TranslucentCustomTabActivity",
)

/** Installed web app windows. */
val WEB_APP_ACTIVITIES = setOf(
    "org.chromium.chrome.browser.webapps.WebappActivity",
    "org.chromium.chrome.browser.webapps.SameTaskWebApkActivity",
)

/** Firefox shows quick windows and installed web apps in this one screen. */
val QUICK_TAB_OR_WEB_APP_ACTIVITIES = setOf(
    "org.mozilla.fenix.customtabs.ExternalAppBrowserActivity",
)

/** Screens that only start a web app window and then close. */
val WEB_APP_LAUNCHER_ACTIVITIES = setOf(
    "mozilla.components.feature.pwa.WebAppLauncherActivity",
    "org.chromium.chrome.browser.webapps.WebappLauncherActivity",
    "org.chromium.chrome.browser.webapps.SecureWebAppLauncher",
)
