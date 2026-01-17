一个简单的程序，使得你可以在局域网上便捷的控制路由器上openclash的开启状态。同时利用iperf3实现路由器到设备的测速.  

初次启动程序会自动在"/storage/emulated/0/Android/data/com.lw5.opc/files/"目录下创建config.json配置文件，需按如下格式填入参数  

{
  "host": "192.168.1.1",  
  
  "username": "root",  
  
  "password": "password"  
  
}

后重启应用，方可正常使用。如果你不能正常连接，退出重进是个好办法。  

在color os16中，如果无法获取储存权限，可以尝试在禁用权限监控后用adb执行以下命令  

~~~ ~~~
adb shell pm grant com.lw5.opc android.permission.READ_EXTERNAL_STORAGE
adb shell pm grant com.lw5.opc android.permission.WRITE_EXTERNAL_STORAGE
