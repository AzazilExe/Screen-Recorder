package com.screenrecorder;
import android.app.*;
import android.os.*;
import android.content.*;
import android.media.projection.*;
import android.Manifest;

public class Toggle extends Activity {
 private boolean ready;
 protected void onCreate(Bundle state){
  super.onCreate(state);
  getWindow().setDecorFitsSystemWindows(false);
  if(state!=null)return;
  if(Capture.active){Capture.stop(this);finish();return;}
  NotificationManager nm=getSystemService(NotificationManager.class);
  NotificationChannel channel=new NotificationChannel("recording_quiet","Recording",NotificationManager.IMPORTANCE_LOW);
  channel.setSound(null,null);
  channel.enableVibration(false);
  channel.setShowBadge(false);
  nm.createNotificationChannel(channel);
  ready=true;
 }
 public void onWindowFocusChanged(boolean focused){
  super.onWindowFocusChanged(focused);
  if(!focused||!ready||isFinishing())return;
  ready=false;
  if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=0)
   requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},1);
  else ask();
 }
 public void onRequestPermissionsResult(int code,String[] p,int[] r){
  if(r.length>0 && r[0]==0) ask();
  else finish();
 }
 private void ask(){
  MediaProjectionManager m=getSystemService(MediaProjectionManager.class);
  startActivityForResult(Build.VERSION.SDK_INT>=34 ?
    m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) :
    m.createScreenCaptureIntent(),2);
 }
 protected void onActivityResult(int code,int result,Intent data){
  if(code==2 && result==RESULT_OK && data!=null && !Capture.active)
   startForegroundService(new Intent(this,Capture.class).putExtra("grant",data));
  finish();
  overridePendingTransition(0,0);
 }
}
