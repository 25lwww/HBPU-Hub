package edu.hbpu.hub

/** 趣智校园的两个独立用水板块。 */
enum class QizhiSection(val storageKey:String,val title:String,val subtitle:String,val symbol:String){
    SHOWER("shower","淋浴","热水器 · 洗手台","🚿"),
    DRINKING("drinking","饮水","直饮水机 · 冷水/温水/热水","🚰")
}

data class FoundWaterDevice(val mac:String,val rssi:Int)

data class WaterDevice(
    val name:String,val mac:String,val sn:String,val id:String,val projectId:String,
    val smallTypeId:Int,val bigTypeId:Int,val isBle:Boolean?=true,val favourite:Boolean=false,
    val activeOrder:String="",val owner:Boolean=false,val autoEndAt:Long=0L,val ledgerMac:String=mac,
    val bigTypeName:String="",val smallTypeName:String="",val accountId:String="",val realMac:String=""
){
    val displayName:String get() = formatQizhiDeviceName(name)
    val isDrinking:Boolean get() = isDrinkingWaterDevice(name,bigTypeId,bigTypeName,smallTypeName)
    val kind:QizhiSection get() = if(isDrinking) QizhiSection.DRINKING else QizhiSection.SHOWER
    val waterTemperature:String? get() = qizhiWaterTemperature(name,smallTypeName)
    val typeLabel:String get() = qizhiDeviceTypeLabel(name,bigTypeId,bigTypeName,smallTypeName)
    val statusText:String get() = qizhiStatusText(name,bigTypeId,bigTypeName,smallTypeName)
    val startLabel:String get() = if(isDrinking) "开始接水" else "开始用水"
    val stopLabel:String get() = if(isDrinking) "结束接水" else "结束用水"
}

/** 正向识别饮水机：只有明确证据才算，淋浴设备名称里天然含“热水”，不能拿来兜底。 */
fun isDrinkingWaterDevice(name:String,bigTypeId:Int=0,bigTypeName:String="",smallTypeName:String=""):Boolean =
    bigTypeId==5 || bigTypeName.contains("饮") ||
        name.contains("饮水") || name.contains("直饮") || name.contains("开水机") ||
        name.contains("开水器") || name.contains("冷水")

fun qizhiWaterTemperature(name:String,smallTypeName:String=""):String?{
    fun classify(text:String):String?=when{
        text.contains("温水")->"温水"
        text.contains("冷水")||text.contains("凉水")->"冷水"
        text.contains("热水")||text.contains("开水")->"热水"
        else->null
    }
    return classify(smallTypeName).takeIf{it!=null} ?: classify(name)
}

fun qizhiDeviceTypeLabel(name:String,bigTypeId:Int=0,bigTypeName:String="",smallTypeName:String=""):String{
    if(isDrinkingWaterDevice(name,bigTypeId,bigTypeName,smallTypeName)){
        val temp=qizhiWaterTemperature(name,smallTypeName)
        return if(temp!=null) "直饮水机 · $temp" else "直饮水机"
    }
    return if(name.startsWith("洗手台")) "洗手台热水器" else "卫生间热水器"
}

fun qizhiStatusText(name:String,bigTypeId:Int=0,bigTypeName:String="",smallTypeName:String=""):String{
    if(isDrinkingWaterDevice(name,bigTypeId,bigTypeName,smallTypeName)){
        val temp=qizhiWaterTemperature(name,smallTypeName)
        return if(temp!=null) "正在接$temp" else "正在接水"
    }
    return if(name.startsWith("洗手台")) "正在洗漱中" else "正在沐浴中"
}

/** 对齐 LinYu 的设备名精简，界面用的显示名；台账/收藏仍用原始 name。 */
fun formatQizhiDeviceName(name:String):String{
    var s=name
        .replace(Regex("^热水[器表变][- ]*"),"")
        .replace(Regex("^直饮[- ]*(开水|冷水|热水|温水)[- ]*"),"")
        .replace(Regex("^(开水|冷水|温水)[- ]*"),"")
        .replace(Regex("^(平衡|直饮水?机?)[- ]*"),"")
        .replace(Regex("^洗手台\\d*[- ]*"),"")
        .replace(Regex("[- ](直饮)?(开水|冷水|热水|温水)$"),"")
        .replace(Regex("-\\d+层-"),"-")
        .replace(Regex("洗手台$"),"房")
        .replace("-"," ")
        .trim()
    return s.ifEmpty{name}
}

fun billIsDrinkingWater(description:String,deviceTypeName:String,deviceDescription:String):Boolean{
    val name=description.substringAfter(':',missingDelimiterValue=description)
    val all=listOf(description,deviceTypeName,deviceDescription)
    if(all.any{it.contains("饮水")||it.contains("直饮")||it.contains("冷水")||it.contains("开水机")||it.contains("开水器")}) return true
    return name.startsWith("开水")||name.startsWith("温水")||deviceTypeName=="开水"||deviceTypeName=="温水"
}
