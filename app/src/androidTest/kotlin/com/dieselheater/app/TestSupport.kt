package com.dieselheater.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dieselheater.app.ui.HeaterViewModel
import kotlinx.coroutines.runBlocking

/** The view model of a test: created on the main thread (like an activity would), over the real service. */
fun newViewModel(): HeaterViewModel {
    val app = ApplicationProvider.getApplicationContext<Application>()
    var vm: HeaterViewModel? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync { vm = HeaterViewModel(app) }
    return vm!!
}

/** Leave the controller idle, nothing owed to a pretend heater (that would refuse the next connection), and the view model unbound. */
fun cleanUp(vm: HeaterViewModel) {
    runBlocking { vm.withController { it.abandonExit() } }
    InstrumentationRegistry.getInstrumentation().runOnMainSync { vm.release() }
}
