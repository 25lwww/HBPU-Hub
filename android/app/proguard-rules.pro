# WorkManager 通过反射实例化 Worker，保留电量定时任务的构造器。
-keep class edu.fjjxu.hub.DormPowerWorker { <init>(...); }
-keep class edu.fjjxu.hub.KeepAliveService { *; }
