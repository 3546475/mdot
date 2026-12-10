package com.mdot.app.core.update

import com.mdot.app.core.network.HttpStatusException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** 拉取失败的原因分类：只有真正的「网络不通」才算离线，其余 IOException（如空响应体）不算。 */
class ChangelogFailureKindTest {

    @Test
    fun `网络不通类异常判为离线`() {
        assertTrue(UnknownHostException("dns").isNetworkDown())
        assertTrue(SocketTimeoutException("timeout").isNetworkDown())
        assertTrue(ConnectException("refused").isNetworkDown())
        assertTrue(SocketException("reset").isNetworkDown())
    }

    @Test
    fun `非网络类 IO 异常不判为离线`() {
        assertFalse(IOException("空响应体").isNetworkDown())
        assertFalse(HttpStatusException(404).isNetworkDown())
        assertFalse(HttpStatusException(500).isNetworkDown())
    }
}
