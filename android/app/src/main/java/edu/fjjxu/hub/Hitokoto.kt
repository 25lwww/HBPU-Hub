package edu.fjjxu.hub

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 一言随机语句；失败时调用方回退到“你好，今天也顺利”。 */
object HitokotoClient {
    fun fetch():String?=runCatching{
        val conn=(URL("https://v1.hitokoto.cn/?encode=json&charset=utf-8").openConnection() as HttpURLConnection).apply{
            connectTimeout=5000;readTimeout=6000;setRequestProperty("User-Agent","JiangxiaHub/0.2 Android")
        }
        try{
            if(conn.responseCode !in 200..299)return@runCatching null
            val body=conn.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()}
            val json=JSONObject(body)
            val text=json.optString("hitokoto").trim()
            val from=json.optString("from").trim()
            when{
                text.isBlank()->null
                from.isBlank()->text
                else->"$text —— $from"
            }
        }finally{conn.disconnect()}
    }.getOrNull()
}
