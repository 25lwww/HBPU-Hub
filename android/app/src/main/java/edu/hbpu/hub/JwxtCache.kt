package edu.hbpu.hub

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 成绩/考试/学分的本地缓存。网络刷新只更新对应缓存，页面进入时先读缓存。 */
object JwxtCache {
    private const val PREF = "jwxt_data_cache"
    const val ALL_TERMS = "全部学期"
    val version = mutableStateOf(0)
    private fun sp(c:Context)=c.getSharedPreferences(PREF,0)
    private fun bump(){version.value++}
    private fun key(kind:String,term:String)="term_${kind}_${term.replace(" ","_")}"

    class Snapshot<T>(val items:List<T>,val updatedAt:Long)

    private fun gradeToJson(g:JwxtApi.Grade)=JSONObject().put("title",g.title).put("teacher",g.teacher).put("credit",g.credit)
        .put("score",g.score).put("gpa",g.gpa).put("time",g.time).put("submitter",g.submitter).put("percentage",g.percentage)
        .put("classId",g.classId).put("xfjd",g.xfjd).put("courseGroup",g.courseGroup).put("courseCode",g.courseCode).put("courseNature",g.courseNature)
    private fun gradeFromJson(o:JSONObject)=JwxtApi.Grade(o.optString("title"),o.optString("teacher"),o.optString("credit"),o.optString("score"),
        o.optString("gpa"),o.optString("time"),o.optString("submitter"),o.optString("percentage"),o.optString("classId"),o.optString("xfjd"),
        o.optString("courseGroup"),o.optString("courseCode"),o.optString("courseNature"))
    private fun examToJson(e:JwxtApi.Exam)=JSONObject().put("title",e.title).put("time",e.time).put("location",e.location)
        .put("seat",e.seat).put("examName",e.examName).put("teacher",e.teacher).put("note",e.note)
    private fun examFromJson(o:JSONObject)=JwxtApi.Exam(o.optString("title"),o.optString("time"),o.optString("location"),
        o.optString("seat"),o.optString("examName"),o.optString("teacher"),o.optString("note"))
    private fun selectedToJson(s:JwxtApi.SelectedCourse)=JSONObject().put("title",s.title).put("teacher",s.teacher).put("className",s.className).put("classId",s.classId)
    private fun selectedFromJson(o:JSONObject)=JwxtApi.SelectedCourse(o.optString("title"),o.optString("teacher"),o.optString("className"),o.optString("classId"))

    fun grades(c:Context,term:String):Snapshot<JwxtApi.Grade>{
        val p=sp(c);val raw=p.getString(key("grades",term),null)?:return Snapshot(emptyList(),0)
        val arr=runCatching{JSONArray(raw)}.getOrNull()?:return Snapshot(emptyList(),0)
        val out=mutableListOf<JwxtApi.Grade>();for(i in 0 until arr.length())arr.optJSONObject(i)?.let{out.add(gradeFromJson(it))}
        return Snapshot(out,p.getLong(key("grades_at",term),0))
    }
    fun saveGrades(c:Context,term:String,list:List<JwxtApi.Grade>,at:Long=System.currentTimeMillis()){
        val arr=JSONArray();list.forEach{arr.put(gradeToJson(it))}
        sp(c).edit().putString(key("grades",term),arr.toString()).putLong(key("grades_at",term),at).apply();bump()
    }
    fun unpublished(c:Context,term:String):List<JwxtApi.SelectedCourse>{
        val arr=runCatching{JSONArray(sp(c).getString(key("unpub",term),"[]"))}.getOrNull()?:return emptyList()
        val out=mutableListOf<JwxtApi.SelectedCourse>();for(i in 0 until arr.length())arr.optJSONObject(i)?.let{out.add(selectedFromJson(it))};return out
    }
    fun saveUnpublished(c:Context,term:String,list:List<JwxtApi.SelectedCourse>){
        val arr=JSONArray();list.forEach{arr.put(selectedToJson(it))};sp(c).edit().putString(key("unpub",term),arr.toString()).apply()
    }
    fun exams(c:Context,term:String):Snapshot<JwxtApi.Exam>{
        val p=sp(c);val raw=p.getString(key("exams",term),null)?:return Snapshot(emptyList(),0)
        val arr=runCatching{JSONArray(raw)}.getOrNull()?:return Snapshot(emptyList(),0)
        val out=mutableListOf<JwxtApi.Exam>();for(i in 0 until arr.length())arr.optJSONObject(i)?.let{out.add(examFromJson(it))}
        return Snapshot(out,p.getLong(key("exams_at",term),0))
    }
    fun saveExams(c:Context,term:String,list:List<JwxtApi.Exam>,at:Long=System.currentTimeMillis()){
        val arr=JSONArray();list.forEach{arr.put(examToJson(it))}
        sp(c).edit().putString(key("exams",term),arr.toString()).putLong(key("exams_at",term),at).apply();bump()
    }
    fun manualExams(c:Context,term:String):List<JwxtApi.Exam>{
        val arr=runCatching{JSONArray(sp(c).getString(key("manual",term),"[]"))}.getOrNull()?:return emptyList()
        val out=mutableListOf<JwxtApi.Exam>();for(i in 0 until arr.length())arr.optJSONObject(i)?.let{out.add(examFromJson(it))};return out
    }
    fun addManualExam(c:Context,term:String,exam:JwxtApi.Exam){
        val list=(manualExams(c,term)+exam).toMutableList()
        val arr=JSONArray();list.forEach{arr.put(examToJson(it))};sp(c).edit().putString(key("manual",term),arr.toString()).apply();bump()
    }
    fun removeManualExam(c:Context,term:String,index:Int){
        val list=manualExams(c,term).toMutableList();if(index in list.indices)list.removeAt(index)
        val arr=JSONArray();list.forEach{arr.put(examToJson(it))};sp(c).edit().putString(key("manual",term),arr.toString()).apply();bump()
    }
    fun updateManualExam(c:Context,term:String,index:Int,exam:JwxtApi.Exam){
        val list=manualExams(c,term).toMutableList();if(index in list.indices)list[index]=exam
        val arr=JSONArray();list.forEach{arr.put(examToJson(it))};sp(c).edit().putString(key("manual",term),arr.toString()).apply();bump()
    }
    fun removeAutoExam(c:Context,term:String,index:Int){
        val list=exams(c,term).items.toMutableList();if(index in list.indices)list.removeAt(index)
        saveExams(c,term,list)
    }
    fun replaceAutoWithManual(c:Context,term:String,index:Int,exam:JwxtApi.Exam){
        val list=exams(c,term).items.toMutableList();if(index in list.indices)list.removeAt(index)
        saveExams(c,term,list);addManualExam(c,term,exam)
    }
    private fun creditToJson(x:JwxtApi.CreditCourse)=JSONObject().put("title",x.title).put("code",x.code).put("group",x.group).put("credit",x.credit).put("nature",x.nature).put("term",x.term)
    private fun creditFromJson(o:JSONObject)=JwxtApi.CreditCourse(o.optString("title"),o.optString("code"),o.optString("group"),o.optString("credit"),o.optString("nature"),o.optString("term"))
    fun creditCourses(c:Context):Snapshot<JwxtApi.CreditCourse>{
        val p=sp(c);val arr=runCatching{JSONArray(p.getString("credit_courses","[]"))}.getOrNull()?:return Snapshot(emptyList(),0)
        val out=mutableListOf<JwxtApi.CreditCourse>();for(i in 0 until arr.length())arr.optJSONObject(i)?.let{out.add(creditFromJson(it))}
        return Snapshot(out,p.getLong("credit_courses_at",0))
    }
    fun saveCreditCourses(c:Context,list:List<JwxtApi.CreditCourse>,at:Long=System.currentTimeMillis()){
        val arr=JSONArray();list.forEach{arr.put(creditToJson(it))};sp(c).edit().putString("credit_courses",arr.toString()).putLong("credit_courses_at",at).apply();bump()
    }
    fun allExams(c:Context,term:String):List<JwxtApi.Exam> = exams(c,term).items+manualExams(c,term)
    fun updatedText(at:Long):String=if(at<=0)"暂无更新记录" else SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(Date(at))

    private fun examDate(time:String):Long?{
        val m=Regex("(\\d{4})[-/年](\\d{1,2})[-/月](\\d{1,2})").find(time)?:return null
        val y=m.groupValues[1].toIntOrNull()?:return null;val mo=m.groupValues[2].toIntOrNull()?:return null;val d=m.groupValues[3].toIntOrNull()?:return null
        return runCatching{Calendar.getInstance().apply{set(y,mo-1,d,0,0,0);set(Calendar.MILLISECOND,0)}.timeInMillis}.getOrNull()
    }
    private fun todayStart():Long=Calendar.getInstance().apply{set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)}.timeInMillis
    fun examDay(time:String):Long?=examDate(time)
    fun isExamEnded(time:String):Boolean{val d=examDate(time)?:return false;return d<todayStart()}
    fun daysUntilExam(time:String):Int?{val d=examDate(time)?:return null;return ((d-todayStart())/86400000L).toInt()}
    fun nextExam(c:Context,term:Term?=null):JwxtApi.Exam?{
        val title=term?.title?:return null
        val today=todayStart()
        return allExams(c,title).filter{val d=examDate(it.time);d!=null&&d>=today}.minByOrNull{examDate(it.time)!!}
    }
}
