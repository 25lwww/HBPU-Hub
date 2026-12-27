package edu.fjjxu.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalDate
import java.time.YearMonth

@Composable fun TermStartDialog(term:Term,onDismiss:()->Unit,onApply:(LocalDate)->Unit){
    val initial=remember(term.title,term.start){runCatching{LocalDate.parse(term.start)}.getOrDefault(LocalDate.now())}
    var selected by remember{ mutableStateOf(initial) }
    var month by remember{ mutableStateOf(YearMonth.from(initial)) }
    val today=LocalDate.now()
    val startMonday=selected.monday()
    val calculated=Math.floorDiv((today.toEpochDay()-startMonday.toEpochDay()).toInt(),7)+1
    val weekText=when{
        calculated<1->"按此日期尚未开学（第 1 周从 ${startMonday} 开始）"
        calculated>term.count->"按此日期已到第 ${calculated} 周，超过本学期 ${term.count} 周"
        else->"按此日期，今天是第 ${calculated} 周"
    }
    HubDialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Box(Modifier.fillMaxSize().padding(16.dp),contentAlignment=Alignment.Center){
            Surface(shape=RoundedCornerShape(26.dp),color=MaterialTheme.colorScheme.surface,tonalElevation=8.dp,modifier=Modifier.fillMaxWidth()){
                Column(Modifier.padding(18.dp)){
                    Text("设定开学日期",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                    Text("一般为2月22日或9月2日，具体以学校校历为准",fontSize=12.sp,color=Color.Gray)
                    Text(weekText,fontSize=14.sp,fontWeight=FontWeight.Medium,modifier=Modifier.padding(vertical=8.dp))
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                        IconButton(onClick={month=month.minusMonths(1)}){Text("‹",fontSize=24.sp)}
                        Text("${month.year}年${month.monthValue}月",fontWeight=FontWeight.SemiBold)
                        IconButton(onClick={month=month.plusMonths(1)}){Text("›",fontSize=24.sp)}
                    }
                    Row(Modifier.fillMaxWidth()){
                        listOf("一","二","三","四","五","六","日").forEach{
                            Text(it,Modifier.weight(1f),textAlign=TextAlign.Center,fontSize=12.sp,color=Color.Gray)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    val first=month.atDay(1)
                    val offset=first.dayOfWeek.value-1
                    val days=month.lengthOfMonth()
                    val total=offset+days
                    var rowStart=0
                    while(rowStart<total){
                        Row(Modifier.fillMaxWidth()){
                            for(col in 0..6){
                                val idx=rowStart+col
                                if(idx in offset until offset+days){
                                    val day=month.atDay(idx-offset+1)
                                    val isSelected=day==selected
                                    Box(Modifier.weight(1f).height(40.dp),contentAlignment=Alignment.Center){
                                        Box(Modifier.size(34.dp).clip(CircleShape).background(if(isSelected)MaterialTheme.colorScheme.primary else Color.Transparent).clickable{ selected=day },contentAlignment=Alignment.Center){
                                            Text("${day.dayOfMonth}",fontSize=13.sp,color=if(isSelected)Color.White else if(day==today)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,fontWeight=if(isSelected||day==today)FontWeight.SemiBold else FontWeight.Normal)
                                        }
                                    }
                                } else Spacer(Modifier.weight(1f).height(40.dp))
                            }
                        }
                        rowStart+=7
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick=onDismiss){Text("取消")}
                        TextButton(onClick={onApply(selected)}){Text("采用该日期")}
                    }
                }
            }
        }
    }
}
