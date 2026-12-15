package com.andrerinas.openheadunit.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class ProcessNameTest {

    private fun manifest(): String = listOf(
        File("src/main/AndroidManifest.xml"),
        File("app/src/main/AndroidManifest.xml"),
    ).firstOrNull { it.isFile }?.readText()
        ?: error("Could not locate AndroidManifest.xml from ${File(".").absolutePath}")

    private fun processName(): String =
        Regex("""<application[^>]*android:process="([^"]+)"""").find(manifest())?.groupValues?.get(1)
            ?: error("<application> declares no android:process")

    @Test
    fun applicationRunsInTheRenamedProcess() {
        assertEquals("com.andrerinas.ohu", processName())
    }

    @Test
    fun processNameIsNotMatchedByHcnMediaLists() {
        // HCN libaudioclient flags a track as media when strstr(list, processName) hits, after a cut at ':'.
        val name = processName()
        assertFalse("a ':' name is cut back to the package", name.contains(':'))
        assertFalse(HCN_FIXED_MEDIA_LIST.contains(name))
        // media_packages.txt gets the package name of each app that takes audio focus, ours included.
        assertFalse("com.andrerinas.headunitrevived".contains(name))
    }

    private companion object {
        // libaudioclient.so fixed list, Junsun V1 Plus firmware ZE_2026.03.17.12 (strings -a).
        const val HCN_FIXED_MEDIA_LIST =
            "com.edog.car,cn.kuwo.kwmusiccar,com.hcn.AutoMediaPlayer,com.tencent.wecarflow,com.android.bluetooth," +
                "com.tima.carnet.vt,com.google.android.youtube,com.ss.android.ugc.trillvideo.likecom.cloudtvapp6tv." +
                "aplicbuvcom.spotify.musiccom.youku.phone,com.sohu.tv,com.tencent.qqlivepad,com.tencent.news," +
                "com.netease.vopen,com.netease.newsreader.activity,com.ximalaya.ting.android.dingwei:playe," +
                "com.zoulou.dab,com.hcn.audioinputsourcecom.dianshijia.newlive,com.tencent.qqmusiccar," +
                "com.kugou.android.support,com.netease.cloudmusic:play,com.ss.android.ugc.aweme," +
                "com.huawei.dmsdpdevice,com.zjinnova.zlink,/system/bin//LinkSDKServer/system/bin/gocsdk" +
                "com.ss.android.ugc.aweme.lite"
    }
}
