package com.zirakusa.walkie

import android.app.Application
import com.zirakusa.walkie.ipc.HubIpc
import com.zirakusa.walkie.net.Radio

class WalkieApp : Application() {
    override fun onCreate() { super.onCreate(); HubIpc.load(this); Radio.init(this) }
}
