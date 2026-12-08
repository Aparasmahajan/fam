package com.fam.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.fam.app.data.StateRepository
import com.fam.app.service.TrackingController
import com.fam.app.ui.navigation.FamNavHost
import com.fam.app.ui.theme.FamTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var state: StateRepository
    @Inject lateinit var tracking: TrackingController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FamTheme { FamNavHost() } }
    }

    override fun onStart() {
        super.onStart()
        // ARCHITECTURE §8: app foregrounded → sync every group; also the safe moment to (re)start sharing.
        tracking.sync()
        lifecycleScope.launch { state.refreshAll() }
    }
}
