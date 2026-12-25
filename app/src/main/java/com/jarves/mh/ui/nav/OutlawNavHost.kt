package com.jarves.mh.ui.nav

import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.jarves.mh.ui.motion.OutlawSprings

/**
 * Lane N (ADR 0002): the app's one NavHost. Every destination's content is a slot, so the Fil (lane F1), the picker
 * (lane P) and the background runner (lane R/H6) plug in without touching the graph. Start = [Poste]; back is
 * sheet → mission → Poste → exit (Poste is the root, so back there leaves the app).
 */
@Composable
fun OutlawNavHost(
    navController: NavHostController,
    poste: @Composable () -> Unit,
    mission: @Composable (Mission) -> Unit,
    agent: @Composable (Agent) -> Unit,
    settings: @Composable (Settings) -> Unit,
    modifier: Modifier = Modifier,
    /** DSP-A: the Hermes page (C70/P22); UXV1: pushed from the Agents tab and the chat menu. */
    hermes: @Composable () -> Unit = {},
    /** Critic F4 S6: Réglages › Mémoire, app-wide (the global store). */
    memoryFromSettings: @Composable () -> Unit = hermes,
    /** UXV1 (D-UXV1-1): the Projets tab root. */
    projects: @Composable () -> Unit = {},
    /** UXV1 (D-UXV1-1): the Agents tab root. */
    agents: @Composable () -> Unit = {},
    /** 2.0: the Agents space (named agents, Chat · Tâches · Créer). */
    myAgents: @Composable () -> Unit = {},
) {
    NavHost(
        navController = navController,
        startDestination = Poste,
        modifier = modifier,
        enterTransition = { fadeIn(OutlawSprings.fade()) },
        exitTransition = { fadeOut(OutlawSprings.fade()) },
        popEnterTransition = { fadeIn(OutlawSprings.fade()) },
        popExitTransition = { fadeOut(OutlawSprings.fade()) },
    ) {
        composable<Poste> { poste() }
        composable<Mission> { mission(it.toRoute<Mission>()) }
        composable<Agent> { agent(it.toRoute<Agent>()) }
        composable<Settings> { settings(it.toRoute<Settings>()) }
        composable<HermesTab> { hermes() }
        composable<MemoryFromSettings> { memoryFromSettings() }
        composable<ProjectsTab> { projects() }
        composable<AgentsHub> { agents() }
        composable<MyAgents>(
            enterTransition = { slideInHorizontally(OutlawSprings.spec(OutlawSprings.enter)) { it } + fadeIn(OutlawSprings.fade()) },
            popExitTransition = { slideOutHorizontally(OutlawSprings.spec(OutlawSprings.dismiss)) { it } + fadeOut(OutlawSprings.fade()) },
        ) { myAgents() }
    }
}

/**
 * The one rule between the view model (which mission is open, the source of truth for runs) and the back stack.
 * Pure, so it is unit-tested without Compose.
 */
object MissionSync {
    sealed interface Action {
        data class Open(val mission: Mission) : Action
        data object Navigate : Action
        data object Pop : Action
        data object None : Action
    }

    /** The shell: the view model shows [vm]; the stack top is [top] (null = not a mission). */
    fun shell(top: Mission?, vm: Mission?): Action = if (vm != null && vm != top) Action.Navigate else Action.None

    /**
     * A Mission entry for [route]. [vm] = what the view model shows; [seen] = this entry was shown once;
     * [projectIds] = the projects the app knows (startup is READY, so the list is loaded).
     */
    fun entry(route: Mission, vm: Mission?, seen: Boolean, projectIds: Collection<String>): Action = when {
        vm == route -> Action.None
        // The view model closed it (back arrow, project deleted): leave. Another mission shown = the shell moves.
        seen -> if (vm == null) Action.Pop else Action.None
        route.projectId !in projectIds -> Action.Pop
        else -> Action.Open(route)
    }
}
