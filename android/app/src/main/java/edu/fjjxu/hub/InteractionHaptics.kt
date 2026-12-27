package edu.fjjxu.hub

import android.content.Context
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** 全局交互震感：开关值由 PlanStore.load/save 同步，按一次交互轻震 15ms。 */
object HapticSettings {
    @Volatile var enabled:Boolean=false
    @Volatile private var lastTapAt:Long=0L
    fun sync(v:Boolean){enabled=v}
    fun tap(context:Context){
        if(!enabled)return
        val now=SystemClock.uptimeMillis()
        if(now-lastTapAt<50L)return
        lastTapAt=now
        runCatching{
            val v=context.getSystemService(Vibrator::class.java)?:return
            v.vibrate(VibrationEffect.createOneShot(15,VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}

/** Activity 窗口级兜底：Material3 的 Surface/Button/Checkbox/Switch 使用显式 ripple，不走 LocalIndication，
 * 因此这里按 Activity 触摸的“抬起且未移动”统一触发；滚动、拖动不会震。弹窗是独立 Window，由 HubDialog/HubAlertDialog 处理。 */
open class HapticActivity:ComponentActivity(){
    private var downX=0f
    private var downY=0f
    private var moved=false
    private var pointers=0
    override fun dispatchTouchEvent(event:android.view.MotionEvent):Boolean{
        when(event.actionMasked){
            android.view.MotionEvent.ACTION_DOWN->{downX=event.rawX;downY=event.rawY;moved=false;pointers=1}
            android.view.MotionEvent.ACTION_POINTER_DOWN->{pointers++;moved=true}
            android.view.MotionEvent.ACTION_MOVE->{
                if(!moved&&pointers<=1){
                    val slop=android.view.ViewConfiguration.get(this).scaledTouchSlop
                    if(kotlin.math.abs(event.rawX-downX)>slop||kotlin.math.abs(event.rawY-downY)>slop)moved=true
                }
            }
            android.view.MotionEvent.ACTION_UP->{
                if(!moved&&pointers<=1)HapticSettings.tap(this)
                pointers=0
            }
            android.view.MotionEvent.ACTION_CANCEL->{pointers=0;moved=true}
        }
        return super.dispatchTouchEvent(event)
    }
}

/** 给没有 Activity 触摸事件的弹窗内容加一个父级触摸监听（Initial pass 不拦截子组件）。 */
private fun Modifier.hapticTapDetector(context:Context):Modifier=this.then(
    Modifier.pointerInput(context){
        awaitEachGesture{
            val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
            val slop=viewConfiguration.touchSlop
            var moved=false
            while(true){
                val event=awaitPointerEvent(PointerEventPass.Initial)
                val change=event.changes.firstOrNull{it.id==down.id}?:break
                if(!change.pressed){
                    if(!moved)HapticSettings.tap(context)
                    break
                }
                if((change.position-down.position).getDistance()>slop)moved=true
            }
        }
    }
)

@Composable fun HubDialog(onDismissRequest:()->Unit,properties:DialogProperties=DialogProperties(),content:@Composable ()->Unit){
    val context=LocalContext.current.applicationContext
    Dialog(onDismissRequest=onDismissRequest,properties=properties){
        Box(Modifier.hapticTapDetector(context)){content()}
    }
}

@Composable fun HubAlertDialog(
    onDismissRequest:()->Unit,
    confirmButton:@Composable ()->Unit,
    modifier:Modifier=Modifier,
    dismissButton:(@Composable ()->Unit)?=null,
    icon:(@Composable ()->Unit)?=null,
    title:(@Composable ()->Unit)?=null,
    text:(@Composable ()->Unit)?=null,
    shape:Shape=AlertDialogDefaults.shape,
    containerColor:Color=Color.Unspecified,
    iconContentColor:Color=AlertDialogDefaults.iconContentColor,
    titleContentColor:Color=AlertDialogDefaults.titleContentColor,
    textContentColor:Color=AlertDialogDefaults.textContentColor,
    tonalElevation:Dp=AlertDialogDefaults.TonalElevation,
    properties:DialogProperties=DialogProperties()
){
    val context=LocalContext.current.applicationContext
    val resolvedContainer=if(containerColor==Color.Unspecified)MaterialTheme.colorScheme.surface else containerColor
    AlertDialog(onDismissRequest,confirmButton,modifier.then(Modifier.hapticTapDetector(context)),dismissButton,icon,title,text,
        shape,resolvedContainer,iconContentColor,titleContentColor,textContentColor,tonalElevation,properties)
}

/** 监听 PressInteraction.Release（真正点击松手）时才触发轻震；滚动取消不会震。 */
private class HapticObserverNode(private val interactionSource:InteractionSource,private val onRelease:()->Unit):Modifier.Node(){
    private var scope:CoroutineScope?=null
    override fun onAttach(){
        val s=CoroutineScope(Dispatchers.Main.immediate+SupervisorJob())
        scope=s
        s.launch{
            interactionSource.interactions.collect{interaction->
                if(interaction is PressInteraction.Release)onRelease()
            }
        }
    }
    override fun onDetach(){scope?.cancel();scope=null}
}

/** 包装原 Indication：原水波纹/状态层由委托节点继续绘制，同时叠加震动监听。 */
private class HapticIndicationFactory(private val base:Indication,private val onRelease:()->Unit):IndicationNodeFactory{
    override fun create(interactionSource:InteractionSource):DelegatableNode{
        val baseNode=(base as? IndicationNodeFactory)?.create(interactionSource)
        return object:DelegatingNode(){
            init{
                if(baseNode!=null)delegate(baseNode)
                delegate(HapticObserverNode(interactionSource,onRelease))
            }
        }
    }
    override fun equals(other:Any?):Boolean=other is HapticIndicationFactory&&other.base==base
    override fun hashCode():Int=base.hashCode()
}

@Composable fun HubInteractionFeedback(content:@Composable ()->Unit){
    val context=LocalContext.current.applicationContext
    LaunchedEffect(Unit){PlanStore.load(context)}
    val base=LocalIndication.current
    val indication=remember(base){HapticIndicationFactory(base){HapticSettings.tap(context)}}
    CompositionLocalProvider(LocalIndication provides indication){content()}
}
