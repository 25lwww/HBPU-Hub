package edu.fjjxu.hub

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class HubWeather(
    val temperature:Double,val apparent:Double,val code:Int,
    val description:String,val advice:String,val updatedAt:Long
)

object WeatherRepository {
    private const val PREF="hub_weather"
    private const val API_URL="https://api.open-meteo.com/v1/forecast?latitude=26.150&longitude=119.133&current=temperature_2m,apparent_temperature,weather_code,precipitation,wind_speed_10m&timezone=Asia%2FShanghai"
    private fun desc(code:Int):String=when(code){
        0->"晴";1,2->"少云";3->"阴";45,48->"雾";
        51,53,55,56,57->"毛毛雨";61,63,65,66,67,80,81,82->"雨";
        71,73,75,77,85,86->"雪";95,96,99->"雷雨";else->"多云"
    }
    private fun advice(code:Int,temp:Double):String=when{
        code in listOf(51,53,55,56,57,61,63,65,66,67,80,81,82,95,96,99)->"可能下雨，出门带伞"
        code in listOf(71,73,75,77,85,86)->"有降雪，注意保暖防滑"
        temp<=12->"气温偏低，注意添衣"
        temp>=30->"天气偏热，注意防晒补水"
        code==0||code==1->"天气不错，适合出门"
        else->"记得关注天气变化"
    }
    fun cached(c:Context):HubWeather?=runCatching{
        val p=c.getSharedPreferences(PREF,0);val t=p.getFloat("t",Float.NaN);if(t.isNaN())return null
        HubWeather(t.toDouble(),p.getFloat("a",t).toDouble(),p.getInt("code",0),p.getString("desc","")?:"",p.getString("advice","")?:"",p.getLong("at",0))
    }.getOrNull()
    suspend fun fetch(c:Context):HubWeather?=withContext(Dispatchers.IO){
        try{
            val conn=URL(API_URL).openConnection() as HttpURLConnection
            conn.connectTimeout=8000;conn.readTimeout=8000
            val text=conn.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()};conn.disconnect()
            val j=JSONObject(text).optJSONObject("current")?:return@withContext null
            val raw=j.optDouble("temperature_2m",Double.NaN);if(raw.isNaN()||raw < -50.0||raw > 60.0)return@withContext null
            val t=if(kotlin.math.abs(raw)<0.05)0.0 else raw
            val a=j.optDouble("apparent_temperature",t);val code=j.optInt("weather_code",0)
            val w=HubWeather(t,a,code,desc(code),advice(code,t),System.currentTimeMillis())
            c.getSharedPreferences(PREF,0).edit().putFloat("t",t.toFloat()).putFloat("a",a.toFloat()).putInt("code",code).putString("desc",w.description).putString("advice",w.advice).putLong("at",w.updatedAt).apply()
            w
        }catch(_:Throwable){null}
    }
}
