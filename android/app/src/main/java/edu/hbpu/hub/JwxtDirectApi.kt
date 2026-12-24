package edu.hbpu.hub

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import java.time.LocalDate
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher

data class JwxtDirectSession(val username:String,val name:String,val cookies:Map<String,String>)
data class JwxtLoginChallenge(val imageBase64:String)
sealed class JwxtLoginOutcome{
    data class Success(val session:JwxtDirectSession):JwxtLoginOutcome()
    data class Challenge(val imageBase64:String):JwxtLoginOutcome()
    data class Failure(val message:String):JwxtLoginOutcome()
}
class JwxtAuthException(message:String):Exception(message)
class JwxtDirectException(message:String):Exception(message)
data class JwxtTerm(val xnm:String,val xqm:String,val title:String)
data class JwxtGrade(
    val name:String,val courseId:String,val teacher:String,val className:String,
    val credit:Double,val scoreText:String,val scoreNumber:Double?,val officialPoint:Double?,
    val creditPoint:Double?,val gradeNature:String,val courseNature:String,val category:String,
    val term:String,val submitTime:String
)
data class JwxtScheduleCourse(
    val name:String,val teacher:String,val room:String,val day:Int,val first:Int,val last:Int,
    val weeks:String,val sections:String,val termTitle:String
)
data class JwxtExam(
    val name:String,val time:String,val room:String,val campus:String,val seat:String,
    val type:String,val teacher:String,val credit:String,val courseId:String
)
data class JwxtGpaResult(val official:Double?,val rule:Double?,val percent:Double?,val credits:Double,val count:Int)
data class JwxtGpaCourse(val name:String,val credit:Double,val score:Double,val nature:String)

object JwxtDirectCrypto {
    fun rsaEncrypt(password:String,modulusB64:String,exponentB64:String):String{
        val mod=BigInteger(1,Base64.getDecoder().decode(modulusB64))
        val exp=BigInteger(1,Base64.getDecoder().decode(exponentB64))
        val key=KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(mod,exp))
        val cipher=Cipher.getInstance("RSA/ECB/PKCS1Padding");cipher.init(Cipher.ENCRYPT_MODE,key)
        return Base64.getEncoder().encodeToString(cipher.doFinal(password.toByteArray(Charsets.UTF_8)))
    }
}

object JwxtDirectParser {
    private fun text(o:JSONObject,key:String):String=if(o.has(key)&&!o.isNull(key))o.optString(key).trim() else ""
    private fun number(o:JSONObject,key:String):Double?=o.optString(key).trim().toDoubleOrNull()
    private fun scoreOf(cj:String,bfzcj:String):Double?{
        cj.trim().toDoubleOrNull()?.let{return it}
        bfzcj.trim().toDoubleOrNull()?.let{return it}
        return when(cj.trim()){
            "优秀"->92.0;"良好"->82.0;"中等"->72.0;"及格"->62.0;"合格"->62.0
            "不及格"->52.0;"不合格"->52.0;else->null
        }
    }
    private fun items(envelope:JSONObject):JSONArray{
        envelope.optJSONArray("items")?.let{return it}
        envelope.optJSONArray("data")?.let{return it}
        envelope.optJSONObject("data")?.optJSONArray("items")?.let{return it}
        return JSONArray()
    }
    fun parseGradeItems(envelope:JSONObject):List<JwxtGrade>{
        val arr=items(envelope);val out=mutableListOf<JwxtGrade>()
        for(i in 0 until arr.length()){
            val o=arr.optJSONObject(i)?:continue
            val name=text(o,"kcmc");if(name.isBlank())continue
            val cj=text(o,"cj");val bfzcj=text(o,"bfzcj")
            val term=listOf(text(o,"xnmc"),text(o,"xqmmc")).filter{it.isNotBlank()}.joinToString(" ")
            out.add(JwxtGrade(name,text(o,"kch_id").ifBlank{text(o,"kch")},text(o,"jsxm"),text(o,"jxbmc"),
                number(o,"xf")?:0.0,cj.ifBlank{bfzcj},scoreOf(cj,bfzcj),number(o,"jd"),number(o,"xfjd"),
                text(o,"ksxz").ifBlank{"正常考试"},text(o,"kcxzmc"),text(o,"kclbmc"),term,text(o,"tjsj")))
        }
        return out
    }
    private fun sessions(raw:String):Pair<Int,Int>{
        val nums=Regex("\\d+").findAll(raw).mapNotNull{it.value.toIntOrNull()}.toList()
        if(nums.isEmpty())return 1 to 2
        val first=nums[0].coerceIn(1,13);val last=(nums.getOrNull(1)?:first).coerceIn(first,13)
        return first to last
    }
    fun parseSchedule(envelope:JSONObject):List<JwxtScheduleCourse>{
        val arr=envelope.optJSONArray("kbList")?:JSONArray();val out=mutableListOf<JwxtScheduleCourse>()
        for(i in 0 until arr.length()){
            val o=arr.optJSONObject(i)?:continue
            val name=text(o,"kcmc");if(name.isBlank())continue
            val day=text(o,"xqj").toIntOrNull()?.takeIf{it in 1..7}?:continue
            val jc=text(o,"jc");val (first,last)=sessions(jc)
            out.add(JwxtScheduleCourse(name,text(o,"xm"),text(o,"cdmc"),day,first,last,text(o,"zcd"),jc,text(o,"xqmc")))
        }
        return out
    }
    fun parseExams(envelope:JSONObject):List<JwxtExam>{
        val arr=items(envelope);val out=mutableListOf<JwxtExam>()
        for(i in 0 until arr.length()){
            val o=arr.optJSONObject(i)?:continue
            val name=text(o,"kcmc");if(name.isBlank())continue
            out.add(JwxtExam(name,text(o,"kssj"),text(o,"cdmc"),text(o,"cdxqmc"),text(o,"zwh"),
                text(o,"ksmc"),text(o,"jsxx"),text(o,"xf"),text(o,"kch")))
        }
        return out
    }
    fun scheduleRaw(courses:List<JwxtScheduleCourse>):String=courses.joinToString("\u001E"){c->
        listOf(c.day.toString(),c.first.toString(),c.last.toString(),c.name,c.weeks,c.room,c.teacher).joinToString("\u001F")
    }
    fun currentTerm(now:LocalDate=LocalDate.now()):JwxtTerm{
        val y=now.year;val m=now.monthValue
        return when{
            m>=8 -> JwxtTerm(y.toString(),"3","$y-${y+1} 第1学期")
            m==1 -> JwxtTerm((y-1).toString(),"3","${y-1}-$y 第1学期")
            else -> JwxtTerm((y-1).toString(),"12","${y-1}-$y 第2学期")
        }
    }
}

object JwxtGpa {
    fun gradePoint(score:Double?,nature:String):Double{
        if(score==null)return 0.0
        val n=nature.trim()
        return when{
            n.contains("补考")->if(score>=60)1.0 else 0.0
            n.contains("重修")->when{score>=90->4.0;score>=80->3.0;score>=70->2.0;score>=60->1.0;else->0.0}
            else->when{score>=90->4.5;score>=80->3.5;score>=70->2.5;score>=60->1.5;else->0.0}
        }
    }
    fun bestCourses(grades:List<JwxtGrade>,dedupe:Boolean=true):List<JwxtGrade>{
        if(!dedupe)return grades
        val map=linkedMapOf<String,JwxtGrade>()
        for(g in grades){
            val key=g.name;val old=map[key]
            if(old==null||(g.scoreNumber?:-1.0)>(old.scoreNumber?:-1.0))map[key]=g
        }
        return map.values.toList()
    }
    fun compute(grades:List<JwxtGrade>,dedupe:Boolean=true):JwxtGpaResult{
        val rows=bestCourses(grades,dedupe).filter{it.credit>0}
        if(rows.isEmpty())return JwxtGpaResult(null,null,null,0.0,0)
        val credits=rows.sumOf{it.credit}
        var officialSum=0.0;var officialOk=false;var ruleSum=0.0;var percentSum=0.0;var percentOk=false
        var officialCredit=0.0;var percentCredit=0.0
        for(g in rows){
            val cp=g.creditPoint
            if(cp!=null){officialSum+=cp;officialCredit+=g.credit;officialOk=true}
            val op=g.officialPoint
            if(cp==null&&op!=null){officialSum+=op*g.credit;officialCredit+=g.credit;officialOk=true}
            ruleSum+=g.credit*gradePoint(g.scoreNumber,g.gradeNature)
            val s=g.scoreNumber
            if(s!=null){percentSum+=s*g.credit;percentCredit+=g.credit;percentOk=true}
        }
        return JwxtGpaResult(
            if(officialOk&&officialCredit>0)officialSum/officialCredit else null,
            ruleSum/credits,
            if(percentOk&&percentCredit>0)percentSum/percentCredit else null,
            credits,rows.size)
    }
    fun manual(courses:List<JwxtGpaCourse>):JwxtGpaResult{
        val credits=courses.sumOf{it.credit}
        if(courses.isEmpty()||credits<=0)return JwxtGpaResult(null,null,null,0.0,0)
        val sum=courses.sumOf{it.credit*gradePoint(it.score,it.nature)}
        return JwxtGpaResult(null,sum/credits,null,credits,courses.size)
    }
}

class JwxtDirectApi {
    private data class HttpResult(val status:Int,val text:String,val bytes:ByteArray,val headers:Map<String,List<String>>,val location:String)
    private val base="https://jwglnew.hbpu.edu.cn"
    private val ua="Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    private fun form(fields:List<Pair<String,String>>)=fields.joinToString("&"){enc(it.first)+"="+enc(it.second)}
    private fun merge(headers:Map<String,List<String>>,jar:MutableMap<String,String>){
        for((k,vs) in headers){
            if(k==null||!k.equals("Set-Cookie",true))continue
            for(v in vs){val first=v.substringBefore(';');val i=first.indexOf('=');if(i>0)jar[first.substring(0,i).trim()]=first.substring(i+1).trim()}
        }
    }
    private fun cookieHeader(jar:Map<String,String>)=jar.entries.joinToString("; "){it.key+"="+it.value}
    private fun call(method:String,path:String,fields:List<Pair<String,String>>?,jar:MutableMap<String,String>,accept:String="application/json, text/javascript, */*; q=0.01",referer:String?=null,contentType:String?=null):HttpResult{
        val c=URL(base+path).openConnection() as HttpURLConnection
        c.requestMethod=method;c.connectTimeout=15000;c.readTimeout=30000;c.instanceFollowRedirects=false
        c.setRequestProperty("User-Agent",ua);c.setRequestProperty("Accept",accept)
        if(referer!=null)c.setRequestProperty("Referer",base+referer)
        if(cookieHeader(jar).isNotBlank())c.setRequestProperty("Cookie",cookieHeader(jar))
        if(method!="GET"){c.doOutput=true;c.setRequestProperty("Content-Type",contentType ?: "application/x-www-form-urlencoded;charset=UTF-8")}
        if(fields!=null)c.outputStream.use{it.write(form(fields).toByteArray(Charsets.UTF_8))}
        val status=c.responseCode;val stream=if(status in 200..299)c.inputStream else c.errorStream
        val bytes=stream?.use{it.readBytes()}?:ByteArray(0);val text=String(bytes,Charsets.UTF_8)
        val headers=c.headerFields;val loc=c.getHeaderField("Location").orEmpty();c.disconnect()
        merge(headers,jar)
        return HttpResult(status,text,bytes,headers,loc)
    }
    private fun postJson(session:JwxtDirectSession,path:String,fields:List<Pair<String,String>>,referer:String):String{
        val jar=session.cookies.toMutableMap()
        val res=call("POST",path,fields,jar,referer=referer)
        if(res.text.trimStart().startsWith("<")){
            if(res.text.contains("login_slogin",true)||res.text.contains("用户登录"))throw JwxtAuthException("教务会话已过期，请重新登录")
            throw JwxtDirectException("教务接口返回页面（HTTP ${res.status}）")
        }
        if(res.status !in 200..299)throw JwxtDirectException("教务接口 HTTP ${res.status}")
        return res.text
    }
    private fun parseItems(text:String):JSONObject{
        val json=runCatching{JSONObject(text)}.getOrNull()?:throw JwxtDirectException("教务返回了无法解析的数据")
        return json
    }
    fun grades(session:JwxtDirectSession):List<JwxtGrade>{
        var lastError:Throwable?=null
        for(path in listOf("/cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005","/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005")){
            try{
                val text=postJson(session,path,baseGradeFields(),"/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005&layout=default")
                val list=JwxtDirectParser.parseGradeItems(parseItems(text))
                if(list.isNotEmpty())return list
            }catch(e:JwxtAuthException){throw e}catch(e:JwxtDirectException){lastError=e}catch(e:Exception){lastError=e}
        }
        lastError?.let{throw it}
        return emptyList()
    }
    private fun baseGradeFields()=listOf("xnm" to "","xqm" to "","sfzgcj" to "","kcbj" to "","pkey" to "","_search" to "false","nd" to System.currentTimeMillis().toString(),"queryModel.showCount" to "200","queryModel.currentPage" to "1","queryModel.sortName" to "","queryModel.sortOrder" to "asc","time" to "0")
    fun schedule(session:JwxtDirectSession,term:JwxtTerm):List<JwxtScheduleCourse>{
        var lastError:Throwable?=null
        val attempts=listOf(
            "/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151" to listOf("xnm" to term.xnm,"xqm" to term.xqm,"kzlx" to "ck","xsdm" to "","kclbdm" to "","kclxdm" to ""),
            "/kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151" to listOf("xnm" to term.xnm,"xqm" to term.xqm)
        )
        for((path,fields) in attempts){
            try{
                val text=postJson(session,path,fields,"/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151")
                val list=JwxtDirectParser.parseSchedule(JSONObject(text))
                if(list.isNotEmpty())return list
            }catch(e:JwxtAuthException){throw e}catch(e:JwxtDirectException){lastError=e}catch(e:Exception){lastError=e}
        }
        lastError?.let{throw it}
        return emptyList()
    }
    fun exams(session:JwxtDirectSession,term:JwxtTerm):List<JwxtExam>{
        val fields=listOf("xnm" to term.xnm,"xqm" to term.xqm,"ksmcdmb_id" to "","kch" to "","kc" to "","ksrq" to "","kkbm_id" to "","_search" to "false","nd" to System.currentTimeMillis().toString(),"queryModel.showCount" to "200","queryModel.currentPage" to "1","queryModel.sortName" to "","queryModel.sortOrder" to "asc","time" to "0")
        var lastError:Throwable?=null
        for(path in listOf("/kwgl/kscx_cxXsksxxIndex.html?doType=query","/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105")){
            try{
                val text=postJson(session,path,fields,"/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105")
                val list=JwxtDirectParser.parseExams(JSONObject(text))
                if(list.isNotEmpty())return list
            }catch(e:JwxtAuthException){throw e}catch(e:JwxtDirectException){lastError=e}catch(e:Exception){lastError=e}
        }
        lastError?.let{throw it}
        return emptyList()
    }
    inner class LoginFlow{
        val cookies=mutableMapOf<String,String>()
        private var csrf="";private var modulus="";private var exponent=""
        private fun needsCaptcha(html:String)=Regex("id\\s*=\\s*[\"']?yzm",RegexOption.IGNORE_CASE).containsMatchIn(html)||Regex("name\\s*=\\s*[\"']?yzm",RegexOption.IGNORE_CASE).containsMatchIn(html)
        private fun fetchCaptcha():String{
            val r=call("GET","/kaptcha?t=${System.currentTimeMillis()}",null,cookies,accept="image/avif,image/webp,image/apng,image/*,*/*;q=0.8",referer="/xtgl/login_slogin.html")
            if(r.status !in 200..299||r.bytes.isEmpty())throw JwxtDirectException("验证码获取失败")
            return Base64.getEncoder().encodeToString(r.bytes)
        }
        fun prepare():JwxtLoginChallenge?{
            val page=call("GET","/xtgl/login_slogin.html",null,cookies,accept="text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            if(page.status !in 200..299)throw JwxtDirectException("教务登录页打开失败（HTTP ${page.status}）")
            csrf=Regex("id=[\"']csrftoken[\"'][^>]*value=[\"']([^\"']+)").find(page.text)?.groupValues?.getOrNull(1).orEmpty()
            if(csrf.isBlank())throw JwxtDirectException("登录页缺少 CSRF 令牌")
            val key=call("GET","/xtgl/login_getPublicKey.html",null,cookies)
            val j=runCatching{JSONObject(key.text)}.getOrNull()?:throw JwxtDirectException("教务公钥获取失败")
            modulus=j.optString("modulus");exponent=j.optString("exponent")
            if(modulus.isBlank()||exponent.isBlank())throw JwxtDirectException("教务公钥为空")
            return if(needsCaptcha(page.text)) JwxtLoginChallenge(fetchCaptcha()) else null
        }
        fun submit(username:String,password:String,captcha:String?):JwxtLoginOutcome{
            val encrypted=JwxtDirectCrypto.rsaEncrypt(password,modulus,exponent)
            val fields=mutableListOf("csrftoken" to csrf,"yhm" to username,"mm" to encrypted)
            if(!captcha.isNullOrBlank())fields.add("yzm" to captcha.trim())
            val res=call("POST","/xtgl/login_slogin.html",fields,cookies,accept="text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",referer="/xtgl/login_slogin.html")
            val tips=Regex("<p[^>]*id=[\"']tips[\"'][^>]*>(.*?)</p>",RegexOption.DOT_MATCHES_ALL).find(res.text)?.groupValues?.getOrNull(1)?.replace(Regex("<[^>]+>"),"")?.replace("&nbsp;"," ")?.trim().orEmpty()
            if(tips.isNotBlank()){
                if(tips.contains("验证码"))return JwxtLoginOutcome.Challenge(fetchCaptcha())
                return JwxtLoginOutcome.Failure(tips)
            }
            val stillLogin=res.text.contains("login_slogin")||(res.text.contains("id=\"yhm\"")&&res.text.contains("id=\"mm\""))
            if(res.status in 300..399||!stillLogin)return JwxtLoginOutcome.Success(JwxtDirectSession(username,"",cookies.toMap()))
            if(res.text.contains("验证码"))return JwxtLoginOutcome.Challenge(fetchCaptcha())
            return JwxtLoginOutcome.Failure("登录未成功，请检查账号密码或验证码")
        }
    }
}
