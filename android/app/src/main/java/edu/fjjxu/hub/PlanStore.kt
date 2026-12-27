package edu.fjjxu.hub

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.time.LocalDate

object PlanStore {
    private val json=Json { ignoreUnknownKeys=true; encodeDefaults=true }
    fun load(c:Context):Plan {
        val sp=c.getSharedPreferences("plan",0)
        val p=runCatching { json.decodeFromString<Plan>(sp.getString("data","")!!) }.getOrElse { Plan() }
            .let{ p -> if(p.terms.any{it.count!=25}) p.copy(terms=p.terms.map{it.copy(count=25)}) else p }
            .let{ p -> if(p.endMinutes !in setOf(0,5,10,15,20,30)) p.copy(endMinutes=0) else p }
        if(!sp.getBoolean("defaults_v2",false)){
            val np=p.copy(enabled=true,start=true,minutes=10,end=true,endMinutes=0,summary=true,summaryTime="21:00",sound=0,full=false,showOtherWeeks=false,theme=0)
            sp.edit().putString("data",json.encodeToString(np)).putBoolean("defaults_v2",true).apply()
            HapticSettings.sync(np.haptic)
            return np
        }
        HapticSettings.sync(p.haptic)
        return p
    }
    fun save(c:Context,p:Plan) {
        HapticSettings.sync(p.haptic)
        c.getSharedPreferences("plan",0).edit().putString("data",json.encodeToString(p)).apply()
        Thread({ reschedule(c); refreshWidgets(c) },"hub-plan-save").start()
    }
    fun export(p:Plan)=json.encodeToString(p)
    fun parse(s:String)=json.decodeFromString<Plan>(s)
}

fun openJwxt(c:Context) {
    val i=Intent(c,JwxtActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    c.startActivity(i)
}

/** Loads the saved plan and resolves the term to show without discarding a user's explicit term selection. */
fun displayPlan(c:Context):Plan{
    val loaded=PlanStore.load(c)
    val now=LocalDate.now()
    val active=loaded.activeTerm.takeIf{t->loaded.terms.any{it.title==t}}
        ?: loaded.terms.firstOrNull{val s=it.firstMonday();!now.isBefore(s)&&now.isBefore(s.plusWeeks(it.count.toLong()))}?.title
        ?: loaded.terms.first().title
    return loaded.copy(activeTerm=active)
}
