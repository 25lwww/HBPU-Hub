package edu.fjjxu.hub

import android.util.Log

/** Minimal local log adapter used by the LinYu BLE protocol implementation. */
object HubLogger {
    private const val TAG="JXHub-BLE"
    fun i(message:String){Log.i(TAG,message)}
    fun w(message:String){Log.w(TAG,message)}
    fun e(message:String,error:Throwable?){Log.e(TAG,message,error)}
}
