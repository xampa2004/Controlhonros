package es.controlhornos.app;

import android.app.*;
import android.content.*;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.util.Log;

/**
 * Insiste con el aviso hasta que se para a mano: suena una vez y vuelve a sonar un minuto después,
 * sin límite de tiempo. Se para al abrir la app, al pulsar RECOGIDA o al descartar la notificación.
 */
public class RingService extends Service {
    private static final long GAP_MS=60000L;       // espera entre un aviso y el siguiente
    private MediaPlayer player;
    private Vibrator vibrator;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable ring=()->play();
    private String pieceSoundUri;  // sonido específico de esta tirada (URI original del picker)
    private long ovenId;           // ID del horno para buscar la copia MediaStore

    /** Arranca en primer plano con la notificación del aviso ya construida. */
    static void start(Context c,int notifId,Notification n, long ovenId, String pieceSoundUri){
        Intent i=new Intent(c,RingService.class)
            .putExtra("notif_id",notifId)
            .putExtra("notif",n)
            .putExtra("oven_id", ovenId)
            .putExtra("sound_uri", pieceSoundUri);
        try{
            if(Build.VERSION.SDK_INT>=26) c.startForegroundService(i);
            else c.startService(i);
        }catch(Exception e){
            // Si el móvil no deja arrancar el servicio, al menos suena una vez (el canal ya lo hace).
            try{ ((NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(notifId,n); }
            catch(Exception ignored){}
        }
    }

    static void stop(Context c){
        try{ c.stopService(new Intent(c,RingService.class)); }catch(Exception ignored){}
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null && AlarmReceiver.STOP_RING.equals(intent.getAction())){
            stopSelf(); return START_NOT_STICKY;
        }
        int notifId=intent==null?1:intent.getIntExtra("notif_id",1);
        Notification n=null;
        pieceSoundUri = intent!=null ? intent.getStringExtra("sound_uri") : null;
        ovenId = intent!=null ? intent.getLongExtra("oven_id", 0) : 0;
        if(intent!=null){
            Parcelable extra=intent.getParcelableExtra("notif");
            if(extra instanceof Notification) n=(Notification)extra;
        }
        try{
            if(n!=null) startForeground(notifId,n);
        }catch(Exception e){
            Log.w("RingService","sin primer plano",e);
        }
        // El primer aviso lo da la notificación (canal con sonido). Solo lo da el servicio si el audio
        // está únicamente en la copia privada global, que el sistema no puede leer.
        boolean servicePlaysFirst=AlarmReceiver.soundFile(this)!=null && AlarmReceiver.mediaSound(this)==null && (pieceSoundUri==null || pieceSoundUri.isEmpty()) && ovenId<=0;
        handler.removeCallbacks(ring);
        handler.postDelayed(ring,servicePlaysFirst?0:GAP_MS);
        return START_NOT_STICKY;
    }

    /** Un aviso: el tono entero una sola vez (sin bucle) y la vibración de ese aviso. */
    private void play(){
        stopPlaying();
        handler.removeCallbacks(ring);
        boolean repeat=AlarmReceiver.repeat(this);
        String file=AlarmReceiver.soundFile(this);
        Uri u = null;
        
        // Prioridad: MediaStore del horno > MediaStore global > copia privada global > sonido del sistema
        Uri ovenMedia = AlarmReceiver.ovenMediaSound(this, ovenId);
        if(ovenMedia != null){
            u = ovenMedia;
        } else if(pieceSoundUri != null && !pieceSoundUri.isEmpty()){
            u = Uri.parse(pieceSoundUri);
        } else if(file!=null){
            u = null; // usaremos file
        } else {
            u = AlarmReceiver.sound(this);
        }
        
        if(file!=null || u!=null){
            try{
                player=new MediaPlayer();
                player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
                if(file!=null) player.setDataSource(file); else player.setDataSource(this,u);
                player.setLooping(false);
                player.prepare();
                if(!repeat){
                    // Un solo aviso: al acabar el tono se retira el servicio y queda la notificación.
                    player.setOnCompletionListener(mp->{
                        try{ stopForeground(STOP_FOREGROUND_DETACH); }catch(Exception ignored){}
                        stopSelf();
                    });
                }
                player.start();
                if(repeat){
                    // Siguiente aviso un minuto después de que empiece éste (y nunca encima del actual).
                    handler.postDelayed(ring,Math.max(GAP_MS,player.getDuration()+1000L));
                }
            }catch(Exception e){
                Log.w("RingService","no se pudo reproducir "+(file!=null?file:u),e);
                releasePlayer();
            }
        }
        if(repeat && player==null) handler.postDelayed(ring,GAP_MS); // silencio o error: se reintenta igual
        if(AlarmReceiver.vibrate(this)) vibrateNow();
    }

    /** Vibración del aviso; en Android 12+ se marca como alarma para que el móvil no la silencie. */
    private void vibrateNow(){
        try{
            VibrationEffect e=VibrationEffect.createWaveform(new long[]{0,700,500},-1);
            if(Build.VERSION.SDK_INT>=31){
                VibratorManager vm=(VibratorManager)getSystemService(VIBRATOR_MANAGER_SERVICE);
                vibrator=vm.getDefaultVibrator();
                vibrator.vibrate(e,new android.os.VibrationAttributes.Builder()
                    .setUsage(android.os.VibrationAttributes.USAGE_ALARM).build());
            } else {
                vibrator=(Vibrator)getSystemService(VIBRATOR_SERVICE);
                vibrator.vibrate(e);
            }
        }catch(Exception ignored){}
    }

    private void releasePlayer(){
        if(player!=null){ try{player.release();}catch(Exception ignored){} player=null; }
    }
    private void stopPlaying(){
        if(player!=null){ try{player.stop();}catch(Exception ignored){} releasePlayer(); }
        if(vibrator!=null){ try{vibrator.cancel();}catch(Exception ignored){} vibrator=null; }
    }

    @Override public void onDestroy(){
        handler.removeCallbacks(ring);
        stopPlaying();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i){ return null; }
}