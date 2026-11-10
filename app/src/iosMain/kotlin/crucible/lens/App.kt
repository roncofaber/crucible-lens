package crucible.lens

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import crucible.lens.data.network.ConnectivityObserver
import crucible.lens.data.preferences.AppPreferences
import crucible.lens.data.preferences.IosAppPreferences
import crucible.lens.di.initKoin
import crucible.lens.ui.navigation.NavGraph
import crucible.lens.ui.theme.CrucibleScannerTheme
import org.koin.dsl.module
import org.koin.mp.KoinPlatformTools

@Composable
actual fun App() {
    val prefs = remember {
        ConnectivityObserver.init(Unit)
        if (KoinPlatformTools.defaultContext().getOrNull() == null) {
            val iosPrefs = IosAppPreferences()
            initKoin(platformModule = module { single<AppPreferences> { iosPrefs } })
        }
        KoinPlatformTools.defaultContext().get().get<AppPreferences>()
    }
    val navController = rememberNavController()

    // Only collect what's needed for theming - NavGraph collects everything else
    val themeMode by prefs.themeMode.collectAsStateWithLifecycle()
    val accentColor by prefs.accentColor.collectAsStateWithLifecycle()
    val accentContrast by prefs.accentContrast.collectAsStateWithLifecycle()
    val preferencesLoaded by prefs.isLoaded.collectAsStateWithLifecycle()
    val deepLinkTarget by IosDeepLinkHandler.deepLinkTarget.collectAsStateWithLifecycle()
    val darkTheme = themeMode == AppPreferences.THEME_MODE_DARK ||
        (themeMode == AppPreferences.THEME_MODE_SYSTEM && isSystemInDarkTheme())

    CrucibleScannerTheme(
        darkTheme = darkTheme,
        dynamicColor = false,
        accentColor = accentColor,
        accentContrast = accentContrast
    ) {
        if (preferencesLoaded) {
            NavGraph(
                navController = navController,
                deepLinkTarget = deepLinkTarget,
                onDeepLinkOpened = IosDeepLinkHandler::clear
            )
        }
    }
}
