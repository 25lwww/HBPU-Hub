package edu.hbpu.hub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.HazeStyle

data class HubColors(
    val bgTop:Color,val bgBottom:Color,val surface:Color,val fg:Color,
    val secondary:Color,val accent:Color,val line:Color,val dark:Boolean
)

fun hubColors(dark:Boolean):HubColors=if(dark)HubColors(
    bgTop=Color(0xFF0D1726),bgBottom=Color(0xFF132238),surface=Color(0xFF1B2B42),
    fg=Color(0xFFEAF3FF),secondary=Color(0xFFA7BCD7),accent=Color(0xFF8FC2FF),line=Color(0xFF2B3D58),dark=true
)else HubColors(
    bgTop=Color(0xFFF4FAFF),bgBottom=Color(0xFFE5F2FF),surface=Color(0xFFFDFEFF),
    fg=Color(0xFF17324D),secondary=Color(0xFF5D7690),accent=Color(0xFF2F7BFF),line=Color(0xFFD6E6F7),dark=false
)

@Composable fun HubSkyBackground(colors:HubColors,content:@Composable ()->Unit){
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(colors.bgTop,colors.bgBottom)))){content()}
}

@Composable fun HubGlassCard(
    colors:HubColors,modifier:Modifier=Modifier,radius:Int=24,
    onClick:(()->Unit)?=null,content:@Composable ()->Unit
){
    val shape=RoundedCornerShape(radius.dp)
    val color=if(colors.dark)colors.surface.copy(alpha=.84f) else Color.White.copy(alpha=.78f)
    val base=if(onClick!=null)modifier.clip(shape).background(color).clickable(onClick=onClick) else modifier.clip(shape).background(color)
    Box(base){content()}
}

@Composable fun HubGroupTitle(title:String,colors:HubColors,modifier:Modifier=Modifier){
    Text(title,modifier=modifier.padding(start=4.dp,top=2.dp,bottom=8.dp),fontSize=13.sp,fontWeight=FontWeight.Bold,color=colors.accent)
}

@Composable fun HubWeatherMini(weather:HubWeather?,loading:Boolean,colors:HubColors,haze:HazeState,modifier:Modifier=Modifier,onClick:()->Unit={}){
    HubGlassCard(colors,modifier.hazeEffect(haze,HazeStyle(backgroundColor=colors.surface.copy(alpha=if(colors.dark)0.30f else 0.20f),blurRadius=16.dp,tints=emptyList())),radius=18,onClick=onClick){
        Column(Modifier.padding(horizontal=10.dp,vertical=6.dp),horizontalAlignment=androidx.compose.ui.Alignment.End){
            Text("黄石市下陆区",fontSize=8.sp,color=colors.secondary)
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                Text(if(weather==null)"☁" else when(weather.code){0->"☀";1,2->"⛅";45,48->"☁";else->"🌧"},fontSize=18.sp)
                Spacer(Modifier.width(4.dp))
                val t=weather?.let{ if(kotlin.math.abs(it.temperature)<0.05)0.0 else it.temperature }
                Text(if(weather!=null)String.format(java.util.Locale.US,"%.0f°",t) else if(loading)"…" else "--",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=colors.fg)
            }
        }
    }
}

@Composable fun HubWeatherCard(weather:HubWeather?,loading:Boolean,colors:HubColors,modifier:Modifier=Modifier){
    HubGlassCard(colors,modifier.fillMaxWidth(),radius=24){
        Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text("黄石市下陆区 · 晴空",fontSize=12.sp,color=colors.secondary)
                Spacer(Modifier.height(4.dp))
                if(weather!=null){
                    Text(String.format(java.util.Locale.US,"%.0f°",weather.temperature),fontSize=32.sp,fontWeight=FontWeight.Bold,color=colors.fg)
                    Text("${weather.description} · 体感 ${String.format(java.util.Locale.US,"%.0f°",weather.apparent)}",fontSize=12.sp,color=colors.secondary)
                }else{
                    Text(if(loading)"正在获取天气…" else "天气暂不可用",fontSize=15.sp,color=colors.secondary)
                }
            }
            Column(horizontalAlignment=androidx.compose.ui.Alignment.End){
                Text(if(weather==null)"☁" else when(weather.code){0->"☀";1,2->"⛅";3,45,48->"☁";else->"🌧"},fontSize=34.sp)
                if(weather!=null)Text(weather.advice,fontSize=11.sp,color=colors.secondary,textAlign=androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
}

@Composable fun HubExpandableHeader(title:String,expanded:Boolean,onToggle:()->Unit,colors:HubColors,action:String?=null,onAction:()->Unit={}){
    Row(Modifier.fillMaxWidth().padding(bottom=8.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
        Text(title,Modifier.weight(1f),fontSize=17.sp,fontWeight=FontWeight.Bold,color=colors.fg)
        if(action!=null)TextButton(onClick=onAction){Text(action,fontSize=12.sp)}
        TextButton(onClick=onToggle){Text(if(expanded)"收起" else "展开",fontSize=12.sp)}
    }
}


fun ColorScheme.hubSurfaces(dark:Boolean):ColorScheme{
    val hc=hubColors(dark)
    return copy(
        surfaceContainerLowest=hc.surface,surfaceContainerLow=hc.surface,surfaceContainer=hc.surface,
        surfaceContainerHigh=hc.surface,surfaceContainerHighest=hc.surface,surfaceVariant=hc.surface,
        onSurfaceVariant=hc.secondary,outline=hc.line,outlineVariant=hc.line,
        secondaryContainer=hc.accent.copy(alpha=.16f),onSecondaryContainer=hc.fg
    )
}
