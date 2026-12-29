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
import java.util.concurrent.LinkedBlockingQueue;

public class Capture extends Service {
 static volatile boolean active;
 volatile boolean done,closed;
 Handler events;
 Thread reader;
 final LinkedBlockingQueue<Integer> inputs=new LinkedBlockingQueue<>();
 final Queue<Runnable> pending=new ArrayDeque<>();
 final Track picture=new Track(),music=new Track();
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
   if(active)requestStop();else stopSelf();
   return START_NOT_STICKY;
  }
  if(active)return START_NOT_STICKY;
  active=true; done=false;Quick.refresh();
  startForeground(1,new Notification.Builder(this,"recording_quiet").setSmallIcon(R.drawable.record)
    .setContentTitle("Recording screen")
    .build());
  Intent grant=i.getParcelableExtra("grant");
  HandlerThread worker=new HandlerThread("Capture");
  worker.start();
  events=new Handler(worker.getLooper());
  events.post(()->record(grant));
  return START_NOT_STICKY;
 }
 public void onDestroy(){requestStop();super.onDestroy();}
 static void safe(Runnable f){try{f.run();}catch(Exception ignored){}}
 void record(Intent grant){
  try{
   projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,grant);
   projection.registerCallback(new MediaProjection.Callback(){public void onStop(){requestStop();}},main);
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
   video.setCallback(picture,events);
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
   sound.setCallback(music,events);
   sound.configure(a,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
   sound.start();

   ContentValues cv=new ContentValues();
   cv.put("_display_name","Screen_"+System.currentTimeMillis()+".mp4");
   cv.put("mime_type","video/mp4");cv.put("relative_path","Movies/Screen Recorder");cv.put("is_pending",1);
   uri=getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,cv);
   try(ParcelFileDescriptor fd=getContentResolver().openFileDescriptor(uri,"rw")){
    mux=new MediaMuxer(fd.getFileDescriptor(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
   }
   origin=System.nanoTime()/1000;
   display=projection.createVirtualDisplay("Screen Recorder",w,h,dm.densityDpi,
     DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,surface,null,main);
   audio.startRecording();
   int frameBytes=audio.getFormat().getFrameSizeInBytes();
   reader=new Thread(()->feedAudio(rate,frameBytes),"Audio");
   reader.start();
   events.postDelayed(()->{if(!started)finish();},6000);
  }catch(Exception e){finish();}
 }

 // The only blocking audio read runs off the codec and muxer thread.
 void feedAudio(int rate,int frameBytes){
  long frames=0,offset=0;
  try{
   while(!closed){
    int slot=inputs.take();
    if(closed)return;
    ByteBuffer buf=sound.getInputBuffer(slot);
    buf.clear();
    int n=done?0:audio.read(buf,Math.min(4096,buf.capacity()),AudioRecord.READ_BLOCKING);
    if(closed)return;
    if(n<=0){
     if(!done)requestStop();
     sound.queueInputBuffer(slot,0,0,offset+frames*1000000L/rate,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
     return;
    }
    if(frames==0)offset=Math.max(0,System.nanoTime()/1000-origin-n*1000000L/(rate*frameBytes));
    sound.queueInputBuffer(slot,0,n,offset+frames*1000000L/rate,0);
    frames+=n/frameBytes;
   }
  }catch(InterruptedException e){Thread.currentThread().interrupt();}
   catch(RuntimeException e){requestStop();}
 }

 void requestStop(){
  if(events!=null)events.post(()->{
   if(done||closed)return;
   done=true;
   safe(()->display.setSurface(null));
   safe(()->video.signalEndOfInputStream());
   safe(()->audio.stop());
   events.postDelayed(this::finish,3000);
  });
 }

 // Both codecs deliver callbacks on the same looper. Only this looper writes MP4.
 final class Track extends MediaCodec.Callback{
  int index=-1;
  boolean eos;
  long last=-1;
  public void onInputBufferAvailable(MediaCodec codec,int slot){
   if(!closed && codec==sound)inputs.offer(slot);
  }
  public void onError(MediaCodec codec,MediaCodec.CodecException error){finish();}
  public void onOutputFormatChanged(MediaCodec codec,MediaFormat format){
   if(closed||index>=0)return;
   try{
    index=mux.addTrack(format);
    if(picture.index>=0 && music.index>=0){
     mux.start();started=true;
     while(!pending.isEmpty())pending.remove().run();
    }
   }catch(RuntimeException e){finish();}
  }
  public void onOutputBufferAvailable(MediaCodec codec,int k,MediaCodec.BufferInfo info){
   if(closed)return;
   try{
    if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
     ByteBuffer buf=codec.getOutputBuffer(k);
     last=Math.max(last+1,info.presentationTimeUs-(codec==video?origin:0));
     info.presentationTimeUs=last;
     if(started)mux.writeSampleData(index,buf,info);
     else{
      ByteBuffer copy=ByteBuffer.allocateDirect(info.size);
      copy.put(buf);copy.flip();
      MediaCodec.BufferInfo b=new MediaCodec.BufferInfo();
      b.set(0,info.size,last,info.flags);
      pending.add(()->mux.writeSampleData(index,copy,b));
     }
     if(codec==video)hasVideo=true;else hasAudio=true;
    }
    eos=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
    codec.releaseOutputBuffer(k,false);
    if(picture.eos && music.eos)finish();
   }catch(RuntimeException e){finish();}
  }
 }

 void finish(){
  if(closed)return;
  closed=true;
  if(!done && audio!=null)safe(()->audio.stop());
  if(reader!=null){
   reader.interrupt();
   try{reader.join(1000);}catch(InterruptedException e){Thread.currentThread().interrupt();}
  }
  boolean saved=false;
  try{
   if(started && hasVideo && hasAudio){
    mux.stop();mux.release();mux=null;
    ContentValues cv=new ContentValues();
    cv.put("is_pending",0);
    saved=getContentResolver().update(uri,cv,null,null)>0;
   }
  }catch(RuntimeException ignored){}
  pending.clear();
  safe(()->display.release());safe(()->audio.release());safe(()->sound.release());
  safe(()->video.release());safe(()->surface.release());safe(()->mux.release());safe(()->projection.stop());
  if(!saved && uri!=null)safe(()->getContentResolver().delete(uri,null,null));
  events.getLooper().quit();
  main.post(()->{
   active=false;Quick.refresh();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
  });
 }
}
