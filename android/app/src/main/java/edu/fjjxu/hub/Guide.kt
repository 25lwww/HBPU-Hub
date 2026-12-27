package edu.fjjxu.hub

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat

data class GuideImage(val id:String,val title:String,val resId:Int,val section:String)

object Guides {
    val images=listOf(
        GuideImage("cal_1","上学期校历",R.drawable.guide_calendar_1,"校历"),
        GuideImage("cal_2","下学期校历",R.drawable.guide_calendar_2,"校历"),
        GuideImage("course_select","选课教程",R.drawable.guide_course_select,"选课"),
        GuideImage("map_1","校园地图1",R.drawable.guide_map_1,"校园地图"),
        GuideImage("map_2","校园地图2",R.drawable.guide_map_2,"校园地图"),
        GuideImage("map_3","校园地图3",R.drawable.guide_map_3,"校园地图"),
        GuideImage("map_4","校园地图4",R.drawable.guide_map_4,"校园地图"),
        GuideImage("map_5","校园地图5",R.drawable.guide_map_5,"校园地图"),
        GuideImage("express","快递站点",R.drawable.guide_express,"校园生活"),
        GuideImage("wifi","校园WiFi账密",R.drawable.guide_wifi,"校园生活")
    )
    val sections=listOf("校历","选课","校园生活","校园地图")
    fun byId(id:String)=images.firstOrNull{it.id==id}
}

fun openGuides(c:Context){c.startActivity(Intent(c,GuideActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}

class GuideActivity:HapticActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        enableEdgeToEdge();super.onCreate(savedInstanceState)
        setContent{
            val plan=remember{PlanStore.load(applicationContext)}
            val dark=when(plan.theme){1->true;2->false;else->isSystemInDarkTheme()}
            val bg=if(dark)Color(0xFF0D1726) else Color(0xFFF4FAFF)
            val surface=if(dark)Color(0xFF1B2B42) else Color.White
            val fg=if(dark)Color(0xFFEAF3FF) else Color(0xFF17324D)
            val scheme=if(dark)darkColorScheme(primary=Color(0xFF8FC2FF),secondary=Color(0xFFB6C3E0),background=bg,surface=surface,onBackground=fg,onSurface=fg).hubSurfaces(dark)
                else lightColorScheme(primary=Color(0xFF2F7BFF),secondary=Color(0xFF6483DC),background=bg,surface=surface,onBackground=fg,onSurface=fg).hubSurfaces(dark)
            SideEffect{
                runCatching{
                    val c=WindowCompat.getInsetsController(window,window.decorView)
                    c.isAppearanceLightStatusBars=!dark
                    c.isAppearanceLightNavigationBars=!dark
                }
            }
            MaterialTheme(colorScheme=scheme){
                HubInteractionFeedback { GuideScreen(onBack={finish()}) }
            }
        }
    }
}

@Composable fun GuideScreen(onBack:()->Unit){
    var zoom by remember{mutableStateOf<GuideImage?>(null)}
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)){
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)){
            Row(Modifier.fillMaxWidth().padding(4.dp),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=onBack){Text("返回")}
                Text("必备指南",Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold)
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal=15.dp),verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(bottom=28.dp)){
                Guides.sections.forEach{section->
                    item(key="section_$section"){
                        Text(section,fontSize=18.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onBackground,modifier=Modifier.padding(top=8.dp,start=2.dp))
                    }
                    items(Guides.images.filter{it.section==section},key={it.id}){img->
                        GuideImageCard(img){zoom=img}
                    }
                }
            }
        }
    }
    zoom?.let{GuideZoomDialog(it){zoom=null}}
}

@Composable fun GuideImageCard(img:GuideImage,onClick:()->Unit){
    val painter=painterResource(img.resId)
    val size=painter.intrinsicSize
    val ratio=if(size.width>0f&&size.height>0f&&size.width.isFinite()&&size.height.isFinite())size.width/size.height else 1f
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).clickable(onClick=onClick)){
        Image(painter,img.title,Modifier.fillMaxWidth().aspectRatio(ratio),contentScale=ContentScale.Fit)
        Text(img.title,Modifier.padding(horizontal=10.dp,vertical=7.dp),fontSize=13.sp,color=MaterialTheme.colorScheme.onSurface,fontWeight=FontWeight.Medium)
    }
}

@Composable fun GuideZoomDialog(img:GuideImage,onDismiss:()->Unit){
    HubDialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Box(Modifier.fillMaxSize().background(Color.Black)){
            val painter=painterResource(img.resId)
            var scale by remember(img.id){mutableFloatStateOf(1f)}
            var offset by remember(img.id){mutableStateOf(Offset.Zero)}
            Box(Modifier.fillMaxSize()
                .pointerInput(img.id){
                    detectTransformGestures{_,pan,zoom,_->
                        val next=(scale*zoom).coerceIn(1f,5f)
                        scale=next
                        if(next>1f)offset+=pan else offset=Offset.Zero
                    }
                }
                .pointerInput(img.id){
                    detectTapGestures(onDoubleTap={scale=if(scale>1f)1f else 2.5f;offset=Offset.Zero})
                },contentAlignment=Alignment.Center){
                Image(painter,img.title,Modifier.fillMaxSize().graphicsLayer{
                    scaleX=scale;scaleY=scale;translationX=offset.x;translationY=offset.y
                },contentScale=ContentScale.Fit)
            }
            TextButton(onClick=onDismiss,modifier=Modifier.align(Alignment.TopEnd).padding(10.dp)){Text("关闭",color=Color.White)}
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable fun GuidePickerDialog(current:List<String>,onDismiss:()->Unit,onSave:(List<String>)->Unit){
 val allIds=Guides.images.map{it.id}
 var selected by remember{ mutableStateOf(current.toSet()) }
 var items by remember{ mutableStateOf((current.filter{it in allIds}+allIds.filter{it !in current}).distinct()) }
 var dragging by remember{ mutableStateOf<String?>(null) }
 var dragOffset by remember{ mutableFloatStateOf(0f) }
 val rowHeight=46.dp
 val rowHeightPx=with(LocalDensity.current){rowHeight.toPx()}
 HubAlertDialog(
  onDismissRequest=onDismiss,
  title={Text("主页必备指南")},
  text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState())){
   Text("默认置顶校园地图1；可追加其他图片。按住右侧三条横杠拖动排序，靠前的显示在前。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
   items.forEach{id->
    val img=Guides.byId(id)?:return@forEach
    key(id){
    Row(Modifier.fillMaxWidth().height(rowHeight).alpha(if(dragging==id)0.6f else 1f),verticalAlignment=Alignment.CenterVertically){
     Row(Modifier.weight(1f).clickable{selected=if(id in selected)selected-id else selected+id},verticalAlignment=Alignment.CenterVertically){
      Checkbox(id in selected,{checked->selected=if(checked)selected+id else selected-id})
      Text("${img.section} · ${img.title}",fontSize=13.sp)
     }
     Box(Modifier.size(42.dp).pointerInput(id){
      detectDragGestures(
       onDragStart={dragging=id;dragOffset=0f},
       onDrag={change,amount->
        change.consume()
        if(dragging==id){
         dragOffset+=amount.y
         val from=items.indexOf(id)
         if(from>=0){
          val shift=(dragOffset/rowHeightPx).roundToInt()
          val to=(from+shift).coerceIn(0,items.lastIndex)
          if(to!=from){
           val list=items.toMutableList();list.removeAt(from);list.add(to,id);items=list
           dragOffset-=(to-from)*rowHeightPx
          }
         }
        }
       },
       onDragEnd={dragging=null;dragOffset=0f},
       onDragCancel={dragging=null;dragOffset=0f}
      )
     },contentAlignment=Alignment.Center){HubIcon("menu",Modifier.size(20.dp),MaterialTheme.colorScheme.primary)}
    }
    }
   }
  }},
  confirmButton={TextButton(onClick={onSave(items.filter{it in selected})}){Text("保存")}},
  dismissButton={TextButton(onClick=onDismiss){Text("取消")}}
 )
}
