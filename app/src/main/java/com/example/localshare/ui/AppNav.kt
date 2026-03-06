package com.example.localshare.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.localshare.ui.screen.ChatScreen
import com.example.localshare.ui.screen.FilesScreen
import com.example.localshare.ui.screen.HomeScreen
import com.example.localshare.ui.screen.HostScreen
import com.example.localshare.ui.screen.JoinScreen
import kotlinx.coroutines.flow.StateFlow

@Composable
fun LocalShareNav(
    vm: LocalShareViewModel,
    modifier: Modifier = Modifier,
    notificationOpenRoom: StateFlow<String?>,
    onNotificationRoomHandled: () -> Unit
) {
    val navController = rememberNavController()
    val currentRoom by vm.roomId.collectAsState()
    val pendingRoom by notificationOpenRoom.collectAsState()

    LaunchedEffect(pendingRoom) {
        val room = pendingRoom ?: return@LaunchedEffect
        vm.setRoom(room)
        navController.navigate("chat/$room") {
            launchSingleTop = true
            restoreState = true
        }
        onNotificationRoomHandled()
    }

    NavHost(
        navController = navController,
        startDestination = "home",
        modifier = modifier
    ) {
        composable("home") {
            HomeScreen(
                vm = vm,
                onHost = { navController.navigate("host") },
                onJoin = { navController.navigate("join") }
            )
        }

        composable("host") {
            HostScreen(
                vm = vm,
                onBack = { navController.popBackStack() },
                onOpenChat = { navController.navigate("chat/$currentRoom") }
            )
        }

        composable("join") {
            JoinScreen(
                vm = vm,
                onBack = { navController.popBackStack() },
                onConnected = { navController.navigate("chat/$currentRoom") }
            )
        }

        composable(
            route = "chat/{roomId}",
            arguments = listOf(navArgument("roomId") { type = NavType.StringType })
        ) { backStackEntry ->
            val roomId = backStackEntry.arguments?.getString("roomId") ?: "main"
            ChatScreen(
                vm = vm,
                roomId = roomId,
                onBack = { navController.popBackStack() }
            )
        }

        composable("files") {
            FilesScreen(
                vm = vm,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
