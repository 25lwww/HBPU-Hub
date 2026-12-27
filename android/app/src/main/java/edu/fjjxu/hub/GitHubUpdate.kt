package edu.fjjxu.hub

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class GithubRelease(val version:String,val notes:String,val apkUrl:String,val ipaUrl:String,val pageUrl:String)

/** 更新弹窗用的数据结构（GitHub Release 来源）。 */
data class UpdateInfo(val version:String,val notes:String,val url:String,val must:Boolean=false)

/**
 * 从 GitHub 仓库的 latest Release 检查更新（Android 取 .apk 资源）。
 * 优先走 gh-proxy 加速接口（支持 REST API 代理），失败才回退官方 api.github.com；
 * 下载链接按版本号统一改写成 v6.gh-proxy.org 加速直链。
 */
object GitHubUpdate {
    private const val API_PROXY="https://gh-proxy.com/https://api.github.com/repos/25lwww/jiangxia-hub/releases/latest"
    private const val API_OFFICIAL="https://api.github.com/repos/25lwww/jiangxia-hub/releases/latest"
    private const val DOWNLOAD_PROXY_PREFIX="https://v6.gh-proxy.org/https://github.com/25lwww/jiangxia-hub/releases/download"
    private const val PAGE_PROXY="https://gh-proxy.com/#https://github.com/25lwww/jiangxia-hub/releases/latest"

    fun fetch():GithubRelease?=fetchFrom(API_PROXY)?:fetchFrom(API_OFFICIAL)

    private fun fetchFrom(api:String):GithubRelease?=runCatching{
        val conn=(URL(api).openConnection() as HttpURLConnection).apply{
            connectTimeout=8000;readTimeout=12000
            setRequestProperty("Accept","application/vnd.github+json")
            setRequestProperty("User-Agent","JiangxiaHub/"+BuildConfig.VERSION_NAME)
        }
        try{
            if(conn.responseCode !in 200..299)return@runCatching null
            val text=conn.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()}
            val j=JSONObject(text)
            val tagRaw=j.optString("tag_name").trim()
            val tag=tagRaw.removePrefix("v").removePrefix("V")
            if(tag.isEmpty())return@runCatching null
            val downloadTag=if(tagRaw.startsWith("v",true))tagRaw else "v$tag"
            var apk="";var ipa=""
            val assets=j.optJSONArray("assets")
            if(assets!=null)for(i in 0 until assets.length()){
                val a=assets.optJSONObject(i)?:continue
                val name=a.optString("name")
                if(name.endsWith(".apk",ignoreCase=true)&&apk.isEmpty())apk="$DOWNLOAD_PROXY_PREFIX/$downloadTag/$name"
                if(name.endsWith(".ipa",ignoreCase=true)&&ipa.isEmpty())ipa="$DOWNLOAD_PROXY_PREFIX/$downloadTag/$name"
            }
            GithubRelease(tag,j.optString("body",""),apk,ipa,PAGE_PROXY)
        }finally{conn.disconnect()}
    }.getOrNull()

    fun isNewer(remote:String,local:String):Boolean{
        // 0.7.21 是一次特殊版本号，语义上排在 0.7.2 之后、0.7.3 之前；按 0.7.2.1 比较，
        // 否则后续 0.7.3 会被误判成比 0.7.21 旧。
        fun parts(s:String):List<Int>{
            val t=s.trim().removePrefix("v").removePrefix("V")
            if(t=="0.7.21")return listOf(0,7,2,1)
            return t.split(".").map{it.toIntOrNull()?:0}
        }
        val a=parts(remote);val b=parts(local)
        for(i in 0 until maxOf(a.size,b.size)){
            val x=a.getOrElse(i){0};val y=b.getOrElse(i){0}
            if(x!=y)return x>y
        }
        return false
    }

    /** 转成现有更新弹窗用的结构（Android 取 apk 下载地址）。 */
    fun asUpdate(r:GithubRelease?):UpdateInfo?{
        if(r==null||r.apkUrl.isBlank())return null
        return UpdateInfo(r.version,r.notes,r.apkUrl)
    }
}
