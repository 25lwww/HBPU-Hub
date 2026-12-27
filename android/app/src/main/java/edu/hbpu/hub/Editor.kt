package edu.hbpu.hub

import androidx.compose.ui.unit.sp

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable fun EditDialog(initial:Lesson,close:()->Unit,save:(Lesson)->Unit,delete:()->Unit){
 var name by remember(initial.id){mutableStateOf(initial.name)};var room by remember(initial.id){mutableStateOf(initial.room)};var teacher by remember(initial.id){mutableStateOf(initial.teacher)};var weeks by remember(initial.id){mutableStateOf(initial.weeks)};var day by remember(initial.id){mutableIntStateOf(initial.day)};var first by remember(initial.id){mutableIntStateOf(initial.first)};var last by remember(initial.id){mutableIntStateOf(initial.last)};var date by remember(initial.id){mutableStateOf(initial.date)};var parity by remember(initial.id){mutableIntStateOf(initial.parity)};var color by remember(initial.id){mutableIntStateOf(if(initial.name.isBlank())kotlin.math.abs(initial.id.hashCode()%11) else initial.color)};var enabled by remember(initial.id){mutableStateOf(initial.enabled)}
 HubAlertDialog(onDismissRequest=close,title={Text(if(initial.name.isBlank())"添加课程" else "编辑课程")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
 OutlinedTextField(name,{name=it},label={Text("课程名称")},singleLine=true);OutlinedTextField(room,{room=it},label={Text("上课地点")},singleLine=true);OutlinedTextField(teacher,{teacher=it},label={Text("任课老师")},singleLine=true)
  if(date.isBlank()){
   Text("星期")
   Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
    (1..7).forEach{n->FilterChip(day==n,{day=n},label={Text("周${listOf("一","二","三","四","五","六","日")[n-1]}",maxLines=1,softWrap=false)})}
   }
   OutlinedTextField(weeks,{weeks=it},label={Text("周次，如 1-6,9-21")},singleLine=true)
   Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
    listOf("全周","单周","双周").forEachIndexed{i,v->FilterChip(parity==i,{parity=i},label={Text(v,maxLines=1,softWrap=false)})}
   }
  }else OutlinedTextField(date,{date=it},label={Text("单次日期 YYYY-MM-DD")},singleLine=true)
  Text("节次范围");Row(verticalAlignment=Alignment.CenterVertically) { Stepper(first,1,times.size){first=it};Text("至");Stepper(last,first,times.size){last=it} }
  Text("课程颜色（新课程默认柔和彩色）")
  Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
   val colorNames=listOf("薰衣草","雾蓝","暖黄","薄荷","莓粉","杏橙","湖青","雾灰","可可棕","青柠","珊瑚粉","樱花粉","榛果棕")
   (0..12).forEach{n->FilterChip(color==n,{color=n},label={Text(colorNames[n],maxLines=1,softWrap=false)})}
  }
  Row(verticalAlignment=Alignment.CenterVertically){Text("启用该课程（小组件/排课显示）",Modifier.weight(1f),fontSize=13.sp);Switch(enabled,{enabled=it})}
  Text("同门课程的其他上课时间，可分别新增同名时段。",style=MaterialTheme.typography.bodySmall)
  }},confirmButton={TextButton(onClick={if(name.isNotBlank()&&first<=last&&runCatching{weeks.split(',').all{val a=it.trim().substringBefore('-').toInt();val b=it.trim().substringAfter('-',it.trim()).toInt();a in 1..53&&b in a..53}}.getOrDefault(false)&&runCatching{date.isBlank()||LocalDate.parse(date).toString()==date}.getOrDefault(false))save(initial.copy(name=name.trim(),room=room.trim(),teacher=teacher.trim(),weeks=weeks,day=day,first=first,last=last,date=date.trim(),parity=parity,color=color,enabled=enabled))}){Text("保存")}},dismissButton={Row{if(initial.name.isNotBlank())TextButton(onClick=delete){Text("删除")};TextButton(onClick=close){Text("取消")}}})
}
@Composable private fun Stepper(value:Int,min:Int,max:Int,change:(Int)->Unit){Row(verticalAlignment=Alignment.CenterVertically){TextButton(onClick={change((value-1).coerceAtLeast(min))}){Text("−")};Text("$value");TextButton(onClick={change((value+1).coerceAtMost(max))}){Text("+")}}}
