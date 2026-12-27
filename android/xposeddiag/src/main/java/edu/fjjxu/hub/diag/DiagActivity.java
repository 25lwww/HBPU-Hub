package edu.fjjxu.hub.diag;

import android.app.Activity;
import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;

public class DiagActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView tv = new TextView(this);
        tv.setPadding(36, 48, 36, 48);
        tv.setTextSize(15);
        tv.setText("江夏提醒诊断（Xposed / LSPosed 模块）\n\n"
            + "1. 在 LSPosed 管理器中启用本模块，作用域勾选：江夏校园通（edu.fjjxu.hub）。\n"
            + "2. 重启目标应用（或重启手机）。\n"
            + "3. 复现一次上课/下课提醒后，用 root/Shizuku 执行：\n\n"
            + "   logcat -d -s JXDIAG\n\n"
            + "   （也可查看 /data/data/edu.fjjxu.hub/files/jxdiag.log）\n\n"
            + "日志会记录：Alerts.onReceive 被调用与 action/时间、reschedule 调用、\n"
            + "AlarmManager.setExactAndAllowWhileIdle / setAlarmClock / cancel 调用及时间戳、\n"
            + "NotificationManager.notify 调用，从而判断是闹钟没设、没投递，还是投递后没发通知。");
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        setContentView(sv);
    }
}
