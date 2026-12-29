package com.screenrecorder;
import android.app.*;
import android.os.*;
import android.content.*;
import android.media.projection.*;
import android.Manifest;

public class Toggle extends Activity {
 protected void onCreate(Bundle state){
  super.onCreate(state);
  getWindow().setDecorFitsSystemWindows(false);
  if(state!=null)return;
  if(Capture.active){Capture.stop(this);finish();}
  else if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=0)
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
