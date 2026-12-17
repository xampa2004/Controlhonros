package es.controlhornos.app;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

public class AlarmReceiver extends BroadcastReceiver {
    static final String CHANNEL="fin_ciclo_hornos";
    /** Acción que llega al descartar la notificación: calla el sonido repetido. */
    static final String STOP_RING="es.controlhornos.app.STOP_RING";

    static boolean vibrate(Context c){
        return !"0".equals(c.getSharedPreferences("ajustes",0).getString("vibrar","1"));
    }
    static boolean repeat(Context c){
        return !"0".equals(c.getSharedPreferences("ajustes",0).getString("repetir","1"));
    }

    /**
     * Canal propio por sonido y por vibración: Android no permite cambiar el sonido ni la vibración
     * de un canal ya creado, así que cada combinación usa el suyo.
     */
    static String channelId(Context c, String pieceSoundUri){
        SharedPreferences p=c.getSharedPreferences("ajustes",0);
        String s=p.getString("alarma_uri",null);
        Uri media=mediaSound(c);
        StringBuilder id=new StringBuilder(CHANNEL).append('_').append(vibrate(c)?"v":"nv");
        if(pieceSoundUri!=null && !pieceSoundUri.isEmpty()){
            // Sonido específico de esta tirada (del horno)
            id.append("_p").append(Integer.toHexString(pieceSoundUri.hashCode()));
        }
        else if(media!=null) id.append("_m").append(Integer.toHexString(media.toString().hashCode()));
        else if(soundFile(c)!=null) id.append("_f");
        else if(s!=null) id.append('_').append(Integer.toHexString(s.hashCode()));
        return id.toString();
    }
    /** Sonido elegido: null (preferencia ausente) = alarma del sistema; vacío = sin sonido. */
    static Uri sound(Context c){
        String s=c.getSharedPreferences("ajustes",0).getString("alarma_uri",null);
        if(s==null){
            Uri u=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            return u!=null?u:RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        }
        if(s.isEmpty()) return null;
        return Uri.parse(s);
    }

    /** Copia propia del audio elegido (los MP3 suenan siempre, sin permisos de por medio). */
    static String soundFile(Context c){
        String p=c.getSharedPreferences("ajustes",0).getString("alarma_file",null);
        if(p==null||p.isEmpty()) return null;
        return new java.io.File(p).isFile()?p:null;
    }

    /**
     * Copia del audio en el almacén multimedia (Descargas). Es la que usa el canal de la notificación:
     * así el propio sistema suena el aviso aunque la app no pueda quedarse en segundo plano.
     */
    static Uri mediaSound(Context c){
        String s=c.getSharedPreferences("ajustes",0).getString("alarma_media",null);
        return s==null||s.isEmpty()?null:Uri.parse(s);
    }

    /**
     * Busca la copia MediaStore del sonido de un horno específico.
     * El archivo se guardó como "aviso_control_hornos_ovenId.ext" en Download/ControlHornos/.
     */
    static Uri ovenMediaSound(Context c, long ovenId){
        if(ovenId<=0) return null;
        try{
            ContentResolver cr=c.getContentResolver();
            String[] projection={MediaStore.MediaColumns._ID};
            String selection=MediaStore.MediaColumns.DISPLAY_NAME+" LIKE ? AND "+MediaStore.MediaColumns.RELATIVE_PATH+"=?";
            String[] args=new String[]{"aviso_control_hornos_"+ovenId+".%", "Download/ControlHornos"};
            try(Cursor cursor=cr.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, args, null)){
                if(cursor!=null && cursor.moveToFirst()){
                    long id=cursor.getLong(0);
                    return Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(id));
                }
            }
        }catch(Exception ignored){}
        return null;
    }

    @Override public void onReceive(Context context, Intent intent){
        if(intent!=null && STOP_RING.equals(intent.getAction())){
            // Parada manual: se calla el aviso y se quita la notificación.
            RingService.stop(context);
            long id=intent.getLongExtra("piece_id",0);
            if(id!=0) try{ ((NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE)).cancel((int)id); }
            catch(Exception ignored){}
            return;
        }
        // Una alarma nunca debe tumbar la app: si algo falla, ese aviso se pierde y ya está.
        try{ avisar(context,intent); }catch(Exception ignored){}
    }

    private void avisar(Context context,Intent intent){
        long id=intent.getLongExtra("piece_id",0);
        String ovenName=intent.getStringExtra("oven_name");
        if(ovenName==null||ovenName.trim().isEmpty()) ovenName="Horno";
        String desc=intent.getStringExtra("description");
        // Sonido específico de esta pieza (viene en el intent si se guardó en la tirada)
        String pieceSoundUri = intent.getStringExtra("sound_uri");
        long ovenId = intent.getLongExtra("oven_id", 0);

        NotificationManager nm=(NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
        String own=soundFile(context);
        Uri media=mediaSound(context);
        if(Build.VERSION.SDK_INT>=26){
            NotificationChannel ch=new NotificationChannel(channelId(context, pieceSoundUri),"Fin de ciclo",NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Avisos cuando termina una tirada");
            // La vibración va en el canal: así vibra aunque el servicio no llegue a arrancar.
            ch.enableVibration(vibrate(context));
            Uri sound=sound(context);
            android.media.AudioAttributes attrs=new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
            // Prioridad de sonido para el canal:
            // 1. Copia MediaStore del horno (si existe)
            // 2. Copia MediaStore global
            // 3. Copia privada global (el canal va en silencio, suena el servicio)
            // 4. Sonido del sistema
            Uri effectiveSound = null;
            Uri ovenMedia = ovenMediaSound(context, ovenId);
            if(ovenMedia != null){
                effectiveSound = ovenMedia;
            } else if(pieceSoundUri != null && !pieceSoundUri.isEmpty()){
                // El URI original del picker puede no ser legible por el sistema; intentamos usarlo como fallback
                effectiveSound = Uri.parse(pieceSoundUri);
            } else if(media!=null){
                effectiveSound = media;
            } else if(own!=null){
                effectiveSound = null; // el canal va en silencio, suena el servicio
            } else {
                effectiveSound = sound;
            }
            ch.setSound(effectiveSound,attrs);
            nm.createNotificationChannel(ch);
        }

        Intent open=new Intent(context,MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi=PendingIntent.getActivity(context,(int)id,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b=Build.VERSION.SDK_INT>=26
            ? new Notification.Builder(context,channelId(context, pieceSoundUri))
            : new Notification.Builder(context).setSound(sound(context));

        String line=(desc==null||desc.trim().isEmpty())?"":(" · "+desc);
        // Parar a mano desde la propia notificación, sin abrir la app.
        PendingIntent stopPi=PendingIntent.getBroadcast(context,(int)id+1000,
            new Intent(context,AlarmReceiver.class).setAction(STOP_RING).putExtra("piece_id",id),
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=b.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(ovenName+": ciclo terminado")
            .setContentText("La tirada ha llegado a su hora prevista"+line)
            .setStyle(new Notification.BigTextStyle().bigText("La tirada de "+ovenName+" ha llegado a su hora prevista."+line))
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_lock_silent_mode,"PARAR",stopPi).build())
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setDeleteIntent(PendingIntent.getBroadcast(context,(int)id,
                new Intent(context,AlarmReceiver.class).setAction(STOP_RING).putExtra("piece_id",id),
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE))
            .setCategory(Notification.CATEGORY_ALARM)
            .setPriority(Notification.PRIORITY_MAX)
            .build();

        if(repeat(context) || own!=null || (pieceSoundUri!=null && !pieceSoundUri.isEmpty()) || ovenId>0){
            // El servicio insiste con el sonido (o lo da él cuando el audio es propio) hasta pararlo a mano.
            RingService.start(context,(int)id,n, ovenId, pieceSoundUri);
        } else {
            try{ nm.notify((int)id,n); } catch(SecurityException ignored){}
        }
    }
}