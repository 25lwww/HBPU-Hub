package edu.fjjxu.hub

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalFoundationApi::class)
@Composable fun QuickFillFab(modifier:Modifier=Modifier,onFill:()->Unit,onEdit:()->Unit){
    Box(modifier.padding(16.dp).size(56.dp).shadow(6.dp,CircleShape).clip(CircleShape)
        .background(MaterialTheme.colorScheme.primary)
        .combinedClickable(onClick=onFill,onLongClick=onEdit),contentAlignment=Alignment.Center){
        HubIcon("key",Modifier.size(26.dp),Color.White)
    }
}

/** Shared login-credential editor used by course import, 教务系统 and 网上办事大厅. Long-press the FAB to open it. */
@Composable fun JwxtCredentialDialog(onDismiss:()->Unit,onSaved:(String,String)->Unit){
    val context=LocalContext.current.applicationContext
    val saved=remember{JwxtStore.loadCredentials(context)}
    var account by remember{mutableStateOf(saved?.first.orEmpty())}
    var password by remember{mutableStateOf(saved?.second.orEmpty())}
    var error by remember{mutableStateOf("")}
    HubAlertDialog(
        onDismissRequest=onDismiss,
        title={Text("教务账密")},
        text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("仅保存在本机（Android Keystore 加密），用于填充教务登录页。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(account,{account=it},Modifier.fillMaxWidth(),label={Text("学号/用户名")},singleLine=true)
            OutlinedTextField(password,{password=it},Modifier.fillMaxWidth(),label={Text("密码")},singleLine=true,visualTransformation=PasswordVisualTransformation())
            if(error.isNotBlank())Text(error,fontSize=12.sp,color=MaterialTheme.colorScheme.error)
        }},
        confirmButton={TextButton(onClick={
            if(account.isNotBlank()&&password.isNotEmpty()){
                if(JwxtStore.saveCredentials(context,account.trim(),password))onSaved(account.trim(),password) else error="保存失败，请重试"
            }else error="请填写账号和密码"
        }){Text("保存")}},
        dismissButton={Row{
            TextButton(onClick={JwxtStore.clear(context);account="";password="";onDismiss()}){Text("清除")}
            TextButton(onClick=onDismiss){Text("取消")}
        }}
    )
}
