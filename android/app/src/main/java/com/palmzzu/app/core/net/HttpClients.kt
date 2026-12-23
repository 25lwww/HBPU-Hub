package com.palmzzu.app.core.net

import okhttp3.OkHttpClient

/** 移植自 PalmZZU 的快递适配器所需的 HTTP 客户端桩。 */
object HttpClients {
    val pickup: OkHttpClient by lazy { OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build() }
}
