package com.screenrecorder;
import android.service.quicksettings.*;
import android.content.*;
import android.app.*;
import android.os.*;

public class Quick extends TileService {
 static Quick listening;
 public void onStartListening(){listening=this; refresh();}
 public void onStopListening(){if(listening==this)listening=null;}
 static void refresh(){
  if(listening==null)return;
  Tile t=listening.getQsTile();
  if(t!=null){t.setState(Capture.active?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);t.updateTile();}
 }
 public void onClick(){
  if(Capture.active){Capture.stop(this);return;}
  Intent i=new Intent(this,Toggle.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  if(Build.VERSION.SDK_INT>=34)
   startActivityAndCollapse(PendingIntent.getActivity(this,0,i,PendingIntent.FLAG_IMMUTABLE));
  else startActivityAndCollapse(i);
 }
}
