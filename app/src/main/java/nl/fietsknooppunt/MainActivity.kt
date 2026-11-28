package nl.fietsknooppunt

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import nl.fietsknooppunt.ui.about.AboutScreen
import nl.fietsknooppunt.ui.about.LicensesScreen
import nl.fietsknooppunt.ui.edit.EditNodesScreen
import nl.fietsknooppunt.ui.edit.EditNodesViewModel
import nl.fietsknooppunt.ui.navigate.NavigateScreen
import nl.fietsknooppunt.ui.navigate.NavigateViewModel
import nl.fietsknooppunt.ui.route.RouteDetailScreen
import nl.fietsknooppunt.ui.route.RouteDetailViewModel
import nl.fietsknooppunt.ui.routes.RouteListScreen
import nl.fietsknooppunt.ui.routes.RouteListViewModel
import nl.fietsknooppunt.ui.settings.SettingsScreen
import nl.fietsknooppunt.ui.theme.FietsknooppuntTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FietsknooppuntTheme { AppNavigation() }
        }
    }
}

@Composable
private fun AppNavigation() {
    val nav = rememberNavController()
    val app = LocalContext.current.app
    val dao = app.database.routeDao()
    val idArg = listOf(navArgument("id") { type = NavType.LongType })

    NavHost(navController = nav, startDestination = "routes") {
        composable("routes") {
            val vm: RouteListViewModel = viewModel(factory = viewModelFactory {
                initializer { RouteListViewModel(dao, app.knooppunten) }
            })
            RouteListScreen(
                vm,
                onOpen = { id -> nav.navigate("route/$id") },
                // Nieuwe route: meteen knooppunten kiezen; het routescherm ligt eronder, zodat
                // Klaar daar uitkomt (met Navigeren bovenaan).
                onCreated = { id ->
                    nav.navigate("route/$id")
                    nav.navigate("route/$id/knooppunten?nieuw=true")
                },
                onSettings = { nav.navigate("instellingen") },
            )
        }
        composable("instellingen") {
            SettingsScreen(app.settings, onBack = { nav.popBackStack() }, onAbout = { nav.navigate("over") })
        }
        composable("over") {
            AboutScreen(onBack = { nav.popBackStack() }, onLicenses = { nav.navigate("over/licenties") })
        }
        composable("over/licenties") {
            LicensesScreen(onBack = { nav.popBackStack() })
        }
        composable("route/{id}", arguments = idArg) { entry ->
            val id = entry.arguments!!.getLong("id")
            val vm: RouteDetailViewModel = viewModel(factory = viewModelFactory {
                initializer { RouteDetailViewModel(id, dao, app.knooppunten, app.offlineMaps) }
            })
            RouteDetailScreen(
                viewModel = vm,
                onBack = { nav.popBackStack() },
                onEditNodes = { nav.navigate("route/$id/knooppunten") },
                onNavigate = { nav.navigate("route/$id/navigeren") },
            )
        }
        composable(
            "route/{id}/knooppunten?nieuw={nieuw}&navigeren={navigeren}",
            arguments = idArg +
                navArgument("nieuw") { type = NavType.BoolType; defaultValue = false } +
                navArgument("navigeren") { type = NavType.BoolType; defaultValue = false },
        ) { entry ->
            val id = entry.arguments!!.getLong("id")
            val isNew = entry.arguments!!.getBoolean("nieuw")
            // Vanuit het navigeren: de navigatie loopt door en neemt de aangepaste route over.
            val navigating = entry.arguments!!.getBoolean("navigeren")
            val vm: EditNodesViewModel = viewModel(factory = viewModelFactory {
                initializer {
                    EditNodesViewModel(
                        id, isNew, dao, app.knooppunten, app.plaatsen, app.settings,
                        navigation = if (navigating) app.navigation else null,
                    )
                }
            })
            EditNodesScreen(
                vm,
                onBack = { discarded ->
                    // Een nieuwe route zonder knooppunten is weggegooid: terug naar de lijst.
                    if (discarded) nav.popBackStack("routes", inclusive = false) else nav.popBackStack()
                },
            )
        }
        composable("route/{id}/navigeren", arguments = idArg) { entry ->
            val id = entry.arguments!!.getLong("id")
            val vm: NavigateViewModel = viewModel(factory = viewModelFactory {
                initializer { NavigateViewModel(id, app.navigation) }
            })
            val mode by app.settings.navigationMode.collectAsStateWithLifecycle()
            NavigateScreen(
                vm,
                keepScreenOn = mode.keepScreenOn,
                voiceOn = mode.voice,
                onVoiceChange = app.settings::setVoiceOn,
                onSettings = { nav.navigate("instellingen") },
                onEditRoute = { nav.navigate("route/$id/knooppunten?navigeren=true") },
                onClose = { nav.popBackStack() },
            )
        }
    }
}
