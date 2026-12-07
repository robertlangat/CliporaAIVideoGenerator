package com.clipora.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.clipora.app.AppContainer
import com.clipora.app.CliporaApp

@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as CliporaApp).container

/** Creates a ViewModel scoped to the current navigation destination with access to the app graph. */
@Composable
inline fun <reified VM : ViewModel> containerViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val container = appContainer()
    return viewModel(key = key, factory = viewModelFactory { initializer { create(container) } })
}
