package com.screenrecorder;
import android.app.*;
import android.content.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import java.nio.*;
import java.util.*;

public class Capture extends Service {
 static volatile boolean active;
 volatile boolean done;
 final Handler main=new Handler(Looper.getMainLooper());
 MediaProjection projection;
 VirtualDisplay display;
 Surface surface;
 AudioRecord audio;
 MediaCodec video,sound;
 MediaMuxer mux;
 Uri uri;
 boolean started,hasVideo,hasAudio;
 long origin;
 static void stop(Context c){c.startService(new Intent(c,Capture.class).setAction("stop"));}
 public IBinder onBind(Intent i){return null;}
 public int onStartCommand(Intent i,int flags,int id){
  if("stop".equals(i.getAction())){
   if(active)done=true;else stopSelf();
   return START_NOT_STICKY;
  }
  if(active)return START_NOT_STICKY;
  active=true; done=false;Quick.refresh();
  NotificationManager nm=getSystemService(NotificationManager.class);
  NotificationChannel channel=new NotificationChannel("recording_quiet","Recording",NotificationManager.IMPORTANCE_LOW);
  channel.setSound(null,null);
  channel.enableVibration(false);
  channel.setShowBadge(false);
  nm.createNotificationChannel(channel);
  startForeground(1,new Notification.Builder(this,"recording_quiet").setSmallIcon(R.drawable.record)
    .setContentTitle("Recording screen")
    .build());
  Intent grant=i.getParcelableExtra("grant");
  new Thread(()->record(grant)).start();
  return START_NOT_STICKY;
 }
 public void onDestroy(){done=true;super.onDestroy();}
 static void safe(Runnable f){try{f.run();}catch(Exception ignored){}}
 void record(Intent grant){
  boolean saved=false;
  try{
   projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,grant);
   projection.registerCallback(new MediaProjection.Callback(){public void onStop(){done=true;}},main);
   Display screen=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
   android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
   screen.getRealMetrics(dm);
   int w=dm.widthPixels,h=dm.heightPixels,fps=Math.round(screen.getRefreshRate());
   video=MediaCodec.createEncoderByType("video/hevc");
   MediaFormat f=MediaFormat.createVideoFormat("video/hevc",w,h);
   f.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
   f.setInteger(MediaFormat.KEY_BIT_RATE,Math.toIntExact((long)w*h*fps/64));
   f.setInteger(MediaFormat.KEY_FRAME_RATE,fps);
   f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
   video.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
   surface=video.createInputSurface();
   video.start();

   AudioPlaybackCaptureConfiguration config=new AudioPlaybackCaptureConfiguration.Builder(projection)
     .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME)
     .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
   final int rate=48000;
   audio=new AudioRecord.Builder().setAudioPlaybackCaptureConfig(config)
     .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()).build();
   MediaFormat a=MediaFormat.createAudioFormat("audio/mp4a-latm",rate,2);
   a.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectHE_PS);
   a.setInteger(MediaFormat.KEY_BIT_RATE,56000);
   sound=MediaCodec.createByCodecName(new MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(a));
   sound.configure(a,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
   sound.start();

   ContentValues cv=new ContentValues();
   cv.put("_display_name","Screen_"+System.currentTimeMillis()+".mp4");
   cv.put("mime_type","video/mp4");cv.put("relative_path","Movies/Screen Recorder");cv.put("is_pending",1);
   uri=getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,cv);
   try(ParcelFileDescriptor fd=getContentResolver().openFileDescriptor(uri,"rw")){
    mux=new MediaMuxer(fd.getFileDescriptor(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
    origin=System.nanoTime()/1000;
    display=projection.createVirtualDisplay("Screen Recorder",w,h,dm.densityDpi,
      DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,surface,null,main);
    audio.startRecording();
    pump(rate,audio.getFormat().getFrameSizeInBytes());
    if(started && hasVideo && hasAudio){
     mux.stop();mux.release();mux=null;
     cv.clear();cv.put("is_pending",0);
     saved=getContentResolver().update(uri,cv,null,null)>0;
    }
   }
  }catch(Exception ignored){
   // End the session without retrying or switching codecs.
  }finally{
   safe(()->display.release());safe(()->audio.release());safe(()->sound.release());
   safe(()->video.release());safe(()->surface.release());safe(()->mux.release());safe(()->projection.stop());
   if(!saved && uri!=null)safe(()->getContentResolver().delete(uri,null,null));
   main.post(()->{
    active=false;Quick.refresh();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
   });
  }
 }
 final class Track{
  MediaCodec codec;
  int index=-1;
  boolean eos;
  long last=-1;
  MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
  Track(MediaCodec c){codec=c;}
  void drain(Track other){
   for(int j=0;j<16&&!eos;j++){
    int k=codec.dequeueOutputBuffer(info,0);
    if(k==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
     index=mux.addTrack(codec.getOutputFormat());
     if(other.index>=0){mux.start();started=true;while(!pending.isEmpty())pending.remove().run();}
    }else if(k<0)return;
    else{
     if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
      ByteBuffer buf=codec.getOutputBuffer(k);

      last=Math.max(last+1,info.presentationTimeUs-(codec==video?origin:0));
      info.presentationTimeUs=last;
      if(started)mux.writeSampleData(index,buf,info);
      else{
       ByteBuffer copy=ByteBuffer.allocateDirect(info.size);copy.put(buf);copy.flip();
       MediaCodec.BufferInfo b=new MediaCodec.BufferInfo();b.set(0,info.size,last,info.flags);
       pending.add(()->mux.writeSampleData(index,copy,b));
      }
      if(codec==video)hasVideo=true;else hasAudio=true;
     }
     eos=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
     codec.releaseOutputBuffer(k,false);
    }
   }
  }
 }
 final Queue<Runnable> pending=new ArrayDeque<>();
 void pump(int rate,int frameBytes)throws Exception{
  Track v=new Track(video),a=new Track(sound);
  long frames=0,offset=0,deadline=0;
  boolean sent=false;
  int slot=-1;
  while(!v.eos||!a.eos){
   if(done&&deadline==0){
    deadline=SystemClock.elapsedRealtime()+3000;
    safe(()->display.setSurface(null));safe(()->video.signalEndOfInputStream());
   }
   if(deadline!=0&&SystemClock.elapsedRealtime()>deadline)break;
   if(!started&&System.nanoTime()/1000-origin>6000000)return;
   if(!sent){
    if(slot<0)slot=sound.dequeueInputBuffer(0);
    if(slot>=0){
     ByteBuffer buf=sound.getInputBuffer(slot);buf.clear();
     int n=deadline!=0?0:audio.read(buf,Math.min(4096,buf.capacity()),AudioRecord.READ_NON_BLOCKING);
     if(n<0){done=true;continue;}
     if(n>0||deadline!=0){
      if(frames==0)offset=Math.max(0,System.nanoTime()/1000-origin-n*1000000L/(rate*frameBytes));
      sent=deadline!=0;
      sound.queueInputBuffer(slot,0,n,offset+frames*1000000L/rate,sent?MediaCodec.BUFFER_FLAG_END_OF_STREAM:0);
      frames+=n/frameBytes;slot=-1;
     }
    }
   }
   v.drain(a);a.drain(v);Thread.sleep(4);
  }
 }
}
