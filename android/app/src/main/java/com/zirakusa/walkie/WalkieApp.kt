package com.zirakusa.walkie

import android.app.Application
import com.zirakusa.walkie.ipc.HubIpc

class WalkieApp : Application() {
    override fun onCreate() { super.onCreate(); HubIpc.load(this) }
}
