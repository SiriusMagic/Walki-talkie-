package com.zirakusa.walkie.ipc

import android.content.Context
import com.zirakusa.walkie.BuildConfig
import com.zirakusa.walkie.net.Radio

/** Arka's door, `content://<applicationId>.hublink` (signature permission; [HubIpc] checks it is Arka and the switch is on). */
class HubLinkProvider : HubIpcProvider() {
    private val mcp by lazy { WalkieMcp(Radio, BuildConfig.VERSION_NAME) }
    override fun run(context: Context, request: String): String? { Radio.init(context); return mcp.answer(request) }
}
