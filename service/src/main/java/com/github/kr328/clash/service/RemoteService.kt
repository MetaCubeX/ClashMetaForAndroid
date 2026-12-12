package com.github.kr328.clash.service

import android.content.Intent
import android.os.IBinder
import com.github.kr328.clash.service.remote.IClashManager
import com.github.kr328.clash.service.remote.IRemoteService
import com.github.kr328.clash.service.remote.IProfileManager
import com.github.kr328.clash.service.remote.wrap
import com.github.kr328.clash.service.util.cancelAndJoinBlocking

class RemoteService : BaseService(), IRemoteService {
    private val binder = this.wrap()

    private lateinit var clash: ClashManager
    private lateinit var profile: ProfileManager
    private lateinit var clashBinder: IClashManager
    private lateinit var profileBinder: IProfileManager

    override fun onCreate() {
        super.onCreate()

        clash = ClashManager(this)
        profile = ProfileManager(this)
        clashBinder = clash.wrap() as IClashManager
        profileBinder = profile.wrap() as IProfileManager
    }

    override fun onDestroy() {
        super.onDestroy()

        clash.cancelAndJoinBlocking()
        profile.cancelAndJoinBlocking()
    }

    override fun onBind(intent: Intent?): IBinder = binder
    override fun clash(): IClashManager = clashBinder
    override fun profile(): IProfileManager = profileBinder
}
