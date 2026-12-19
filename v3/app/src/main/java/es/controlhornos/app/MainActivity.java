package es.controlhornos.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.StyleSpan;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.*;

public class MainActivity extends Activity {
    private Db db;
    private LinearLayout root, content;
    private TextView permissionBanner;
    private Button soundButton;
    private LinearLayout settingsPanel, historyScreen;
    private int screen; // 0 = principal, 1 = ajustes, 2 = historial
    private Button repeatButton;
    private Button vibrateButton;
    private final SimpleDateFormat dayFmt=new SimpleDateFormat("dd/MM/yy",new Locale("es","ES"));
    private final SimpleDateFormat timeFmt=new SimpleDateFormat("HH:mm",new Locale("es","ES"));
    private static final int REQ_SOUND=20;
    private static final int REQ_CSV=21;
    private static final int REQ_FILE=22;
    private static final int REQ_OVEN_SOUND=23;
    private static final int REQ_OVEN_FILE=24;
    private Oven currentOvenSound=null; // horno al que se le está cambiando el sonido
    private long pendingOvenSoundId=0;   // horno esperando fallback a explorador
    private AlertDialog currentOvenConfigDialog=null;
    private Button currentOvenSoundButton=null;
    private final Handler handler=new Handler();
    private final SimpleDateFormat fmt=new SimpleDateFormat("dd/MM/yyyy HH:mm",new Locale("es","ES"));
    private final Runnable ticker=()->{render();handler.postDelayed(this.ticker,1000);};
    
    // Paleta de colores moderna
    private final int PRIMARY = 0xff0d6efd;      // Azul moderno
    private final int PRIMARY_DARK = 0xff0b5ed7;
    private final int PRIMARY_LIGHT = 0xffe7f1ff;
    private final int SURFACE = 0xffffffff;      // Blanco puro para tarjetas
    private final int BACKGROUND = 0xfff8fafc;   // Gris muy claro para fondo
    private final int ON_PRIMARY = 0xffffffff;   // Texto sobre primario
    private final int ON_SURFACE = 0xff1e293b;   // Texto principal (slate-800)
    private final int ON_SURFACE_VARIANT = 0xff64748b; // Texto secundario (slate-500)
    private final int OUTLINE = 0xffe2e8f0;      // Bordes sutiles (slate-200)
    private final int SUCCESS = 0xff10b981;      // Verde esmeralda
    private final int WARNING = 0xfff59e0b;      // Ámbar
    private final int ERROR = 0xffef4444;        // Rojo moderno
    private final int ACCENT_ORANGE = 0xfff97316;
    private final int ACCENT_TEAL = 0xff14b8a6;

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        db=new Db(this);
        // Status bar y navigation bar con color del fondo para look edge-to-edge
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        buildShell();
        // En Android 15 (targetSdk 35) las barras son transparentes: iconos oscuros.
        if(Build.VERSION.SDK_INT>=35){
            WindowInsetsController ic=getWindow().getDecorView().getWindowInsetsController();
            if(ic!=null){
                int light=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(light,light);
            }
        }
        requestNotificationPermissionIfNeeded();
        AlarmUtil.rescheduleAll(this);
        render();
    }
    
    @Override protected void onResume(){
        super.onResume();
        RingService.stop(this);
        copiarSonidoAntiguo();
        render();
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker,1000);
    }

    /** Un sonido elegido en una versión anterior no tenía copia propia: se copia ahora una sola vez. */
    private void copiarSonidoAntiguo(){
        SharedPreferences prefs=getSharedPreferences("ajustes",0);
        String uri=prefs.getString("alarma_uri",null);
        if(uri==null||uri.isEmpty()) return;
        String file=prefs.getString("alarma_file",null);
        if(file!=null&&prefs.getString("alarma_media",null)==null){
            File src=new File(file);
            if(src.isFile()) new Thread(()->{
                String media=publishSound(src,Uri.parse(uri));
                if(media!=null) prefs.edit().putString("alarma_media",media).apply();
            }).start();
            return;
        }
        if(file!=null) return;
        if(uri.equals(prefs.getString("copia_intentada",null))) return;
        prefs.edit().putString("copia_intentada",uri).apply();
        copySound(Uri.parse(uri),false);
    }
    
    @Override protected void onPause(){super.onPause();handler.removeCallbacks(ticker);}
    @Override protected void onDestroy(){super.onDestroy();if(db!=null)db.close();}
    @Override public void onRequestPermissionsResult(int code,String[] perms,int[] results){
        super.onRequestPermissionsResult(code,perms,results);
        render();
    }

    private void buildShell(){
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16),dp(16),dp(16),dp(24));
        root.setBackgroundColor(BACKGROUND);
        scroll.setBackgroundColor(BACKGROUND);
        // Edge-to-edge insets
        scroll.setOnApplyWindowInsetsListener((v,insets)->{
            int top, bottom;
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars());
                top=bars.top; bottom=bars.bottom;
            } else {
                top=insets.getSystemWindowInsetTop(); bottom=insets.getSystemWindowInsetBottom();
            }
            v.setPadding(0,top,0,bottom);
            return insets;
        });
        scroll.addView(root);setContentView(scroll);
        scroll.requestApplyInsets();

        // Header con título y engranaje
        LinearLayout headerRow=new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0,0,0,dp(4));
        root.addView(headerRow);
        
        TextView title=txt("Control de Hornos",28,ON_SURFACE,true);
        title.setLetterSpacing(0.02f);
        headerRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        
        Button gear=iconButton("⚙",PRIMARY_LIGHT,PRIMARY);
        gear.setOnClickListener(v->showScreen(1));
        headerRow.addView(gear);

        // Subtítulo
        TextView sub=txt("Gestiona tus tiradas y avisos de fin de ciclo",14,ON_SURFACE_VARIANT,false);
        sub.setPadding(0,dp(4),0,dp(12));root.addView(sub);

        // Pantalla de historial (oculta inicialmente)
        historyScreen=new LinearLayout(this);historyScreen.setOrientation(LinearLayout.VERTICAL);
        historyScreen.setVisibility(View.GONE);root.addView(historyScreen);

        // Panel de ajustes (oculto inicialmente)
        settingsPanel=new LinearLayout(this);settingsPanel.setOrientation(LinearLayout.VERTICAL);
        root.addView(settingsPanel);
        buildSettingsPanel();

        settingsPanel.setVisibility(View.GONE);

        // Pantalla principal (hornos)
        content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);root.addView(content);
    }

    private void buildSettingsPanel(){
        settingsPanel.removeAllViews();
        
        TextView sh=txt("Ajustes del aviso",18,ON_SURFACE,true);
        sh.setPadding(0,dp(4),0,dp(16));settingsPanel.addView(sh);

        // Banner de permisos
        permissionBanner=txt("",12,WARNING,true);
        permissionBanner.setPadding(dp(14),dp(12),dp(14),dp(12));
        permissionBanner.setBackground(cardBg(WARNING, 0x1a)); // Fondo ámbar al 10%
        settingsPanel.addView(permissionBanner,matchWrap());

        // Botón configurar avisos del móvil
        Button permissions=filledButton("Configurar avisos del móvil",PRIMARY,ON_PRIMARY);
        permissions.setOnClickListener(v->openAlarmSettings());
        LinearLayout.LayoutParams pbp=matchWrap();pbp.topMargin=dp(12);
        settingsPanel.addView(permissions,pbp);

        // Sonido global
        soundButton=outlinedButton("SONIDO DEL AVISO: "+soundName(),PRIMARY,ON_SURFACE);
        soundButton.setOnClickListener(v->pickSound());
        LinearLayout.LayoutParams sbp=matchWrap();sbp.topMargin=dp(12);
        settingsPanel.addView(soundButton,sbp);

        // Probar aviso
        Button test=outlinedButton("Probar el aviso ahora",PRIMARY,ON_SURFACE);
        test.setOnClickListener(v->sendBroadcast(new Intent(this,AlarmReceiver.class)
            .putExtra("piece_id",999999L).putExtra("oven_name","Prueba")
            .putExtra("description","así sonará el aviso de fin de ciclo")));
        LinearLayout.LayoutParams tbp=matchWrap();tbp.topMargin=dp(8);
        settingsPanel.addView(test,tbp);

        // Toggles
        LinearLayout toggles=new LinearLayout(this);toggles.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tgp=matchWrap();tgp.topMargin=dp(12);settingsPanel.addView(toggles,tgp);
        
        repeatButton=toggleButton(repeatLabel(),AlarmReceiver.repeat(this));
        toggles.addView(repeatButton,new LinearLayout.LayoutParams(0,dp(48),1));
        repeatButton.setOnClickListener(v->{
            boolean on=!AlarmReceiver.repeat(this);
            getSharedPreferences("ajustes",0).edit().putString("repetir",on?"1":"0").apply();
            repeatButton.setText(repeatLabel());
            repeatButton.setSelected(on);
            toast(on?"El aviso sonará y volverá a sonar un minuto después hasta que lo pares tú."
                   :"El sonido sonará una sola vez.");
        });
        
        vibrateButton=toggleButton(vibrateLabel(),AlarmReceiver.vibrate(this));
        LinearLayout.LayoutParams vbp=new LinearLayout.LayoutParams(0,dp(48),1);vbp.leftMargin=dp(8);
        toggles.addView(vibrateButton,vbp);
        vibrateButton.setOnClickListener(v->{
            boolean on=!AlarmReceiver.vibrate(this);
            getSharedPreferences("ajustes",0).edit().putString("vibrar",on?"1":"0").apply();
            vibrateButton.setText(vibrateLabel());
            vibrateButton.setSelected(on);
            toast("Vibración "+(on?"activada":"desactivada")+". Se aplica al siguiente aviso.");
        });

        // Añadir horno
        Button addOven=filledButton("+ Añadir horno",SUCCESS,ON_PRIMARY);
        LinearLayout.LayoutParams aop=matchWrap();aop.topMargin=dp(16);
        addOven.setOnClickListener(v->addOvenDialog());
        settingsPanel.addView(addOven,aop);

        // Historial y exportar en ajustes
        LinearLayout histRow=new LinearLayout(this);histRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams hrp=matchWrap();hrp.topMargin=dp(12);
        settingsPanel.addView(histRow,hrp);
        
        Button hist=outlinedButton("Historial de tiradas",PRIMARY,ON_SURFACE);
        hist.setOnClickListener(v->showScreen(2));
        histRow.addView(hist,new LinearLayout.LayoutParams(0,dp(48),1));
        
        Button csv=outlinedButton("Exportar CSV",PRIMARY,ON_SURFACE);
        LinearLayout.LayoutParams csvp=new LinearLayout.LayoutParams(0,dp(48),1);csvp.leftMargin=dp(8);
        csv.setOnClickListener(v->exportCsv());
        histRow.addView(csv,csvp);
    }

    /** Cambia entre la pantalla principal (hornos), los ajustes del aviso y el historial. */
    private void showScreen(int s){
        screen=s;
        settingsPanel.setVisibility(s==1?View.VISIBLE:View.GONE);
        historyScreen.setVisibility(s==2?View.VISIBLE:View.GONE);
        content.setVisibility(s==0?View.VISIBLE:View.GONE);
        if(s==1) buildSettingsPanel(); // Refresca el panel de ajustes al entrar
        if(s==2) renderHistory();
    }
    
    @Override public void onBackPressed(){
        if(screen==2){showScreen(1);return;}
        if(screen!=0){showScreen(0);return;}
        super.onBackPressed();
    }

    private void pickSound(){
        Uri existing = (currentOvenSound!=null && currentOvenSound.soundUri!=null && !currentOvenSound.soundUri.isEmpty())
            ? Uri.parse(currentOvenSound.soundUri)
            : AlarmReceiver.sound(this);
        Intent i=new Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE,RingtoneManager.TYPE_ALARM)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE,"Sonido del aviso de fin de ciclo")
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT,true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT,true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,existing);
        try{ startActivityForResult(i, currentOvenSound!=null ? REQ_OVEN_SOUND : REQ_SOUND); }
        catch(Exception e){ toast("Este móvil no trae selector de sonidos."); }
    }
    
    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(req==REQ_CSV){
            if(res==RESULT_OK&&data!=null&&data.getData()!=null) writeCsv(data.getData());
            return;
        }
        if(req==REQ_FILE){
            if(res==RESULT_OK&&data!=null&&data.getData()!=null) useSound(data.getData(),false);
            return;
        }
        if(req==REQ_OVEN_SOUND){
            if(res==RESULT_OK&&data!=null&&currentOvenSound!=null){
                Uri picked=data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
                String uri=picked==null?"":picked.toString();
                long ovenId=currentOvenSound.id;
                // Guardar URI temporal (picker) y cerrar diálogo
                db.updateOvenSoundUri(ovenId,uri);
                if(currentOvenConfigDialog!=null && currentOvenConfigDialog.isShowing()){
                    currentOvenConfigDialog.dismiss();
                }
                currentOvenConfigDialog=null;
                // Copiar en background con fallback a explorador
                if(picked!=null && !picked.toString().isEmpty()){
                    pendingOvenSoundId=ovenId; // guardar para fallback
                    copyOvenSound(ovenId, picked, true);
                    toast("Guardando sonido...");
                } else {
                    // Silencio o sonido del sistema
                    currentOvenSoundButton=null;
                    currentOvenSound=null;
                    render();
                    toast("Sonido restablecido a global.");
                }
            }
            return;
        }
        if(req==REQ_OVEN_FILE){
            if(res==RESULT_OK&&data!=null&&data.getData()!=null && pendingOvenSoundId!=0){
                useOvenSound(data.getData(), pendingOvenSoundId);
                pendingOvenSoundId=0;
            }
            return;
        }
        if(req!=REQ_SOUND||res!=RESULT_OK||data==null) return;
        useSound(data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI),true);
    }

    private void useSound(Uri picked,boolean askIfFails){
        if(picked!=null){
            try{ getContentResolver().takePersistableUriPermission(picked,Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch(Exception ignored){ }
        }
        getSharedPreferences("ajustes",0).edit().putString("alarma_uri",picked==null?"":picked.toString()).apply();
        copySound(picked,askIfFails);
        soundButton.setText("SONIDO DEL AVISO: "+soundName());
    }

    private void pickFile(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*");
        try{ startActivityForResult(i,REQ_FILE); }
        catch(Exception e){ toast("Este móvil no trae explorador de archivos."); }
    }

    private void pickOvenFile(long ovenId){
        pendingOvenSoundId = ovenId;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*");
        try{ startActivityForResult(i,REQ_OVEN_FILE); }
        catch(Exception e){ toast("Este móvil no trae explorador de archivos."); }
    }

    private void useOvenSound(Uri picked, long ovenId){
        if(picked!=null){
            try{ getContentResolver().takePersistableUriPermission(picked,Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch(Exception ignored){ }
        }
        // Guardar URI temporal y copiar sin fallback (ya venimos del explorador)
        db.updateOvenSoundUri(ovenId, picked==null?"":picked.toString());
        copyOvenSound(ovenId, picked, false);
    }

    private void copySound(Uri picked,boolean askIfFails){
        SharedPreferences prefs=getSharedPreferences("ajustes",0);
        File dst=new File(getFilesDir(),"sonido_aviso");
        if(picked==null||"settings".equals(picked.getAuthority())){
            prefs.edit().remove("alarma_file").remove("alarma_media").apply();
            if(picked!=null) toast("Sonido guardado: "+soundName()+". Se aplica al siguiente aviso.");
            return;
        }
        new Thread(()->{
            try(InputStream in=getContentResolver().openInputStream(picked);
                OutputStream out=new FileOutputStream(dst)){
                if(in==null) throw new IOException("sin acceso");
                byte[] buf=new byte[8192];int n;
                while((n=in.read(buf))>0) out.write(buf,0,n);
                prefs.edit().putString("alarma_file",dst.getAbsolutePath()).apply();
                String media=publishSound(dst,picked);
                if(media==null) prefs.edit().remove("alarma_media").apply();
                else prefs.edit().putString("alarma_media",media).apply();
                runOnUiThread(()->toast(media==null
                    ?"Sonido copiado: "+soundName()+". Ojo: este móvil no deja usarlo como aviso del sistema."
                    :"Sonido guardado: "+soundName()+". Se aplica al siguiente aviso."));
            }catch(Exception e){
                prefs.edit().remove("alarma_file").remove("alarma_media").apply();
                runOnUiThread(()->{
                    if(askIfFails){
                        toast("Ese audio no se deja copiar. Elige el archivo desde el almacenamiento.");
                        pickFile();
                    } else toast("No se pudo copiar ese audio; se usará el sonido del sistema.");
                });
            }
        }).start();
    }

    /** Copia y publica el sonido de un horno específico; actualiza sound_uri del horno con la URI de MediaStore. */
    private void copyOvenSound(long ovenId,Uri picked,boolean askIfFails){
        File dst=new File(getFilesDir(),"sonido_aviso_"+ovenId);
        if(picked==null||"settings".equals(picked.getAuthority())){
            if(dst.exists()) dst.delete();
            db.updateOvenSoundUri(ovenId,"");
            runOnUiThread(()->{
                if(currentOvenSoundButton!=null){
                    currentOvenSoundButton.setText("Sonido: Global");
                    currentOvenSoundButton=null;
                }
                currentOvenSound=null;
                render();
                toast("Sonido restablecido a global.");
            });
            return;
        }
        new Thread(()->{
            try(InputStream in=getContentResolver().openInputStream(picked);
                OutputStream out=new FileOutputStream(dst)){
                if(in==null) throw new IOException("sin acceso");
                byte[] buf=new byte[8192];int n;
                while((n=in.read(buf))>0) out.write(buf,0,n);
                String mediaUri=publishOvenSound(dst,ovenId,picked);
                if(mediaUri!=null){
                    db.updateOvenSoundUri(ovenId, mediaUri);
                    runOnUiThread(()->{
                        if(currentOvenSoundButton!=null){
                            currentOvenSoundButton.setText("Sonido: "+ovenSoundName(db.ovens().stream().filter(o->o.id==ovenId).findFirst().orElse(null)));
                            currentOvenSoundButton=null;
                        }
                        currentOvenSound=null;
                        render();
                        toast("Sonido guardado: "+ovenSoundName(db.ovens().stream().filter(o->o.id==ovenId).findFirst().orElse(null))+". Se aplica a las nuevas tiradas.");
                    });
                }
            }catch(Exception e){
                if(dst.exists()) dst.delete();
                db.updateOvenSoundUri(ovenId,"");
                runOnUiThread(()->{
                    if(currentOvenSoundButton!=null){
                        currentOvenSoundButton.setText("Sonido: Global");
                        currentOvenSoundButton=null;
                    }
                    currentOvenSound=null;
                    render();
                    if(askIfFails){
                        toast("Ese audio no se deja copiar. Elige el archivo desde el almacenamiento.");
                        pickOvenFile(ovenId);
                    } else toast("No se pudo copiar el audio; se usará el global.");
                });
            }
        }).start();
    }

    private String publishOvenSound(File src,long ovenId,Uri picked){
        if(Build.VERSION.SDK_INT<29) return null;
        try{
            ContentResolver cr=getContentResolver();
            String mime=cr.getType(picked);
            if(mime==null||!mime.startsWith("audio/")) mime="audio/mpeg";
            String ext=mime.startsWith("audio/mpeg")?"mp3":mime.substring(6);
            String name="aviso_control_hornos_"+ovenId+"."+ext;
            cr.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                MediaStore.MediaColumns.DISPLAY_NAME+"=?",new String[]{name});
            ContentValues v=new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME,name);
            v.put(MediaStore.MediaColumns.MIME_TYPE,mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/ControlHornos");
            Uri target=cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);
            if(target==null) return null;
            try(InputStream in=new FileInputStream(src);
                OutputStream out=cr.openOutputStream(target)){
                if(out==null) return null;
                byte[] buf=new byte[8192];int n;
                while((n=in.read(buf))>0) out.write(buf,0,n);
            }
            return target.toString();
        }catch(Exception e){ return null; }
    }

    private String publishSound(File src,Uri picked){
        if(Build.VERSION.SDK_INT<29) return null;
        try{
            ContentResolver cr=getContentResolver();
            String mime=cr.getType(picked);
            if(mime==null||!mime.startsWith("audio/")) mime="audio/mpeg";
            String ext=mime.startsWith("audio/mpeg")?"mp3":mime.substring(6);
            String name="aviso_control_hornos."+ext;
            cr.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                MediaStore.MediaColumns.DISPLAY_NAME+"=?",new String[]{name});
            ContentValues v=new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME,name);
            v.put(MediaStore.MediaColumns.MIME_TYPE,mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/ControlHornos");
            Uri target=cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);
            if(target==null) return null;
            try(InputStream in=new FileInputStream(src);
                OutputStream out=cr.openOutputStream(target)){
                if(out==null) return null;
                byte[] buf=new byte[8192];int n;
                while((n=in.read(buf))>0) out.write(buf,0,n);
            }
            return target.toString();
        }catch(Exception e){ return null; }
    }

    private String repeatLabel(){ return "Repetir: "+(AlarmReceiver.repeat(this)?"Sí":"No"); }
    private String vibrateLabel(){ return "Vibrar: "+(AlarmReceiver.vibrate(this)?"Sí":"No"); }
    
    private String soundName(){
        String s=getSharedPreferences("ajustes",0).getString("alarma_uri",null);
        if(s==null) return "Predeterminado";
        if(s.isEmpty()) return "Sin sonido";
        try{
            android.media.Ringtone r=RingtoneManager.getRingtone(this,Uri.parse(s));
            String t=r==null?null:r.getTitle(this);
            if(t!=null&&!t.isEmpty()) return t;
        }catch(Exception ignored){}
        try(android.database.Cursor c=getContentResolver().query(Uri.parse(s),null,null,null,null)){
            if(c!=null&&c.moveToFirst()){
                int i=c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if(i>=0&&c.getString(i)!=null) return c.getString(i);
            }
        }catch(Exception ignored){}
        return "Elegido";
    }

    private void requestNotificationPermissionIfNeeded(){
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},10);
    }

    private boolean notifGranted(){
        return Build.VERSION.SDK_INT<33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED;
    }
    private boolean exactGranted(){
        return Build.VERSION.SDK_INT<31 || ((AlarmManager)getSystemService(ALARM_SERVICE)).canScheduleExactAlarms();
    }
    private boolean batteryOk(){
        return ((android.os.PowerManager)getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
    }

    private void updatePermissionBanner(){
        boolean notif=notifGranted(), exact=exactGranted(), battery=batteryOk();
        if(notif && exact && battery){
            permissionBanner.setVisibility(View.GONE);
        } else {
            permissionBanner.setVisibility(View.VISIBLE);
            StringBuilder sb=new StringBuilder("⚠  Avisos incompletos: ");
            if(!notif) sb.append("faltan permisos de notificaciones. ");
            if(!exact) sb.append("faltan permisos de alarma exacta. ");
            if(!battery) sb.append("el móvil puede retrasar los avisos. ");
            sb.append("Pulsa \"Configurar avisos del móvil\".");
            permissionBanner.setText(sb.toString());
        }
    }

    private void openAlarmSettings(){
        if(!exactGranted()){
            try{ startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:"+getPackageName()))); }
            catch(Exception e){ openAppDetails(); }
            return;
        }
        if(!notifGranted()){
            if(Build.VERSION.SDK_INT>=33 && shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)){
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},10);
            } else { openNotificationSettings(); }
            return;
        }
        if(!batteryOk()){
            try{ startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:"+getPackageName()))); }
            catch(Exception e){ openAppDetails(); }
            return;
        }
        new AlertDialog.Builder(this).setTitle("Avisos configurados")
            .setMessage("Los permisos necesarios están concedidos. Si sigues sin oír el aviso con el móvil en reposo, revisa en OPPO/ColorOS: Ajustes > Aplicaciones > Control de hornos > Batería, y permite el inicio automático y la actividad en segundo plano.")
            .setPositiveButton("Entendido",null).show();
    }

    private void openNotificationSettings(){
        try{ startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())); }
        catch(Exception e){ openAppDetails(); }
    }
    private void openAppDetails(){
        try{ startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:"+getPackageName()))); }
        catch(Exception ignored){ toast("Abre los ajustes del móvil > Aplicaciones > Control de hornos."); }
    }

    private void render(){
        if(content==null) return;
        updatePermissionBanner();
        content.removeAllViews();
        List<Oven> ovens=db.ovens();
        View tl=timelinePanel(ovens);
        if(tl!=null) content.addView(tl);
        if(ovens.isEmpty()){
            View emptyState=emptyStateView("No hay hornos configurados","Pulsa \"Añadir horno\" en ajustes para empezar");
            content.addView(emptyState);
            return;
        }
        for(Oven oven:ovens) content.addView(ovenPanel(oven));
    }

    private View timelinePanel(List<Oven> ovens){
        List<Piece> pieces=db.all();
        if(pieces.isEmpty()) return null;
        LinearLayout panel=card();
        LinearLayout head=new LinearLayout(this);head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);panel.addView(head);
        head.addView(txt("Línea de tiempo",16,ON_SURFACE,true),new LinearLayout.LayoutParams(0,-2,1));
        TextView sub=txt("Todas las tiradas activas · una fila por horno · desliza ↔",13,ON_SURFACE_VARIANT,false);
        sub.setPadding(0,dp(4),0,dp(8));panel.addView(sub);
        HorizontalScrollView hs=new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(new TimelineView(this,ovens,pieces,System.currentTimeMillis()));
        panel.addView(hs);
        return panel;
    }

    private void renderHistory(){
        historyScreen.removeAllViews();
        List<Oven> ovens=db.ovens();
        List<Piece> hist=db.history();
        Map<Long,String> names=new HashMap<>();
        for(Oven o:ovens) names.put(o.id,o.name);
        
        LinearLayout panel=card();
        historyScreen.addView(panel);
        
        LinearLayout head=new LinearLayout(this);head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);panel.addView(head);
        head.addView(txt("Historial",18,ON_SURFACE,true),new LinearLayout.LayoutParams(0,-2,1));
        
        Button csv=outlinedButton("Exportar",PRIMARY,ON_SURFACE);
        csv.setOnClickListener(v->exportCsv());
        head.addView(csv);
        
        Button clear=textButton("Vaciar",ERROR);
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-2,dp(36));clp.leftMargin=dp(8);
        clear.setOnClickListener(v-> new AlertDialog.Builder(this).setTitle("¿Vaciar el historial?")
            .setMessage("Se borrarán las "+hist.size()+" tiradas recogidas. Los hornos y las tiradas activas no se tocan.")
            .setNegativeButton("Cancelar",null)
            .setPositiveButton("Vaciar",(d,w)->{db.clearHistory();renderHistory();}).show());
        head.addView(clear,clp);
        
        if(hist.isEmpty()){
            View empty=emptyStateView("Historial vacío","Cuando pulses RECOGIDA en una tirada, aparecerá aquí");
            empty.setPadding(0,dp(24),0,dp(24));
            panel.addView(empty);
            return;
        }
        int shown=0;
        for(Piece p:hist){
            if(shown++>=30) break;
            LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(4),dp(12),dp(4),dp(4));
            String label=(p.description==null||p.description.trim().isEmpty())?p.label():p.description;
            
            // Título: nombre + fecha
            TextView titleRow=txt(label+"  "+dayFmt.format(new Date(p.start)),16,ON_SURFACE,true);
            row.addView(titleRow);
            
            // Subtítulo: horno + hora
            String ovenName=names.containsKey(p.ovenId)?names.get(p.ovenId):"Horno eliminado";
            row.addView(txt(ovenName+" · "+timeFmt.format(new Date(p.start)),13,ON_SURFACE_VARIANT,false));
            
            // Detalles
            row.addView(txt(p.details(),13,ACCENT_TEAL,false));
            
            // Botones
            LinearLayout acts=new LinearLayout(this);acts.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(-1,-2);ap.topMargin=dp(8);
            row.addView(acts,ap);
            
            Button ed=textButton("Editar",PRIMARY);
            acts.addView(ed,new LinearLayout.LayoutParams(0,dp(36),1));
            ed.setOnClickListener(v->editPiece(p,ovenOf(ovens,p.ovenId)));
            
            Button rm=textButton("Borrar",ERROR);
            LinearLayout.LayoutParams rmp=new LinearLayout.LayoutParams(0,dp(36),1);rmp.leftMargin=dp(8);
            acts.addView(rm,rmp);
            rm.setOnClickListener(v-> new AlertDialog.Builder(this).setTitle("¿Borrar esta tirada del historial?")
                .setMessage("Se quitará de la lista para siempre. No afecta a las tiradas en curso.")
                .setNegativeButton("Cancelar",null)
                .setPositiveButton("Borrar",(d,w)->{db.delete(p.id);renderHistory();}).show());
            panel.addView(row);
        }
    }

    private Oven ovenOf(List<Oven> ovens,long id){
        for(Oven o:ovens) if(o.id==id) return o;
        return new Oven(id,"Horno eliminado",60,"","","","");
    }

    private void exportCsv(){
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_TITLE,"tiradas_hornos.csv");
        try{ startActivityForResult(i,REQ_CSV); }
        catch(Exception e){ toast("Este móvil no permite guardar archivos."); }
    }

    private void writeCsv(Uri target){
        final List<Oven> ovens=db.ovens();
        final List<Piece> hist=db.history();
        new Thread(()->{
            boolean ok=true;
            try(java.io.OutputStream os=getContentResolver().openOutputStream(target,"wt")){
                if(os==null) ok=false;
                else os.write(csvText(ovens,hist).getBytes("UTF-8"));
            }catch(Exception e){ ok=false; }
            final boolean done=ok;
            runOnUiThread(()->toast(done?"Historial exportado ("+hist.size()+" tiradas).":"No se pudo escribir el archivo."));
        }).start();
    }

    private String csvText(List<Oven> ovens,List<Piece> hist){
        Map<Long,String> names=new HashMap<>();
        for(Oven o:ovens) names.put(o.id,o.name);
        StringBuilder sb=new StringBuilder("\uFEFF");
        sb.append("Horno;Descripcion;Entrada;Salida;Duracion;Temperatura;Curva;Formato\n");
        for(Piece p:hist){
            sb.append(csv(names.containsKey(p.ovenId)?names.get(p.ovenId):"Horno eliminado")).append(';')
              .append(csv(p.description)).append(';')
              .append(csv(fmt.format(new Date(p.start)))).append(';')
              .append(csv(fmt.format(new Date(p.end)))).append(';')
              .append(csv(Db.dur(p.duration))).append(';')
              .append(csv(p.temp)).append(';').append(csv(p.curve)).append(';').append(csv(p.format)).append('\n');
        }
        return sb.toString();
    }

    private static String csv(String s){
        if(s==null) return "";
        if(s.indexOf(';')<0&&s.indexOf('"')<0&&s.indexOf('\n')<0) return s;
        return "\""+s.replace("\"","\"\"")+"\"";
    }

    // ======== UI Helpers modernos ========

    private LinearLayout card(){
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16),dp(16),dp(16),dp(16));
        panel.setBackground(cardBg(SURFACE, 0));
        panel.setElevation(dp(2));
        LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-1,-2);pp.topMargin=dp(12);
        panel.setLayoutParams(pp);
        // Sombra para API < 21
        if(Build.VERSION.SDK_INT<21) panel.setBackgroundDrawable(cardBgWithShadow());
        return panel;
    }

    private GradientDrawable cardBg(int color, int alphaOverlay){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(16));
        if(alphaOverlay>0){
            d.setStroke(dp(1), (alphaOverlay<<24) | OUTLINE);
        }
        return d;
    }
    
    private GradientDrawable cardBgWithShadow(){
        GradientDrawable d=new GradientDrawable();
        d.setColor(SURFACE);
        d.setCornerRadius(dp(16));
        // Simular sombra con layer-list no es posible en código simple, usamos elevation
        return d;
    }

    private TextView txt(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if(bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setLineHeight((int)(size*1.4));
        return t;
    }

    private Button filledButton(String text,int bgColor,int textColor){
        Button b=new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setTextColor(textColor);
        b.setAllCaps(false);
        b.setTypeface(null, android.graphics.Typeface.BOLD);
        b.setBackground(btnBg(bgColor));
        b.setPadding(dp(20),dp(12),dp(20),dp(12));
        b.setMinHeight(dp(48));
        return b;
    }

    private Button outlinedButton(String text,int strokeColor,int textColor){
        Button b=new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setTextColor(textColor);
        b.setAllCaps(false);
        b.setTypeface(null, android.graphics.Typeface.BOLD);
        b.setBackground(btnOutlineBg(strokeColor));
        b.setPadding(dp(20),dp(12),dp(20),dp(12));
        b.setMinHeight(dp(48));
        return b;
    }

    private Button textButton(String text,int textColor){
        Button b=new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(textColor);
        b.setAllCaps(false);
        b.setTypeface(null, android.graphics.Typeface.BOLD);
        b.setBackground(btnTransparentBg());
        b.setPadding(dp(12),dp(8),dp(12),dp(8));
        b.setMinHeight(dp(36));
        return b;
    }

    private Button iconButton(String text,int bgColor,int textColor){
        Button b=new Button(this);
        b.setText(text);
        b.setTextSize(22);
        b.setTextColor(textColor);
        b.setAllCaps(false);
        b.setBackground(circleBg(bgColor));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(44),dp(44));
        b.setLayoutParams(lp);
        return b;
    }

    private Button toggleButton(String text,boolean selected){
        Button b=new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(selected?PRIMARY:ON_SURFACE_VARIANT);
        b.setAllCaps(false);
        b.setTypeface(null, android.graphics.Typeface.BOLD);
        b.setBackground(selected?btnBg(PRIMARY_LIGHT):btnOutlineBg(OUTLINE));
        b.setSelected(selected);
        b.setPadding(dp(16),dp(10),dp(16),dp(10));
        b.setMinHeight(dp(44));
        return b;
    }

    private GradientDrawable btnBg(int color){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(12));
        return d;
    }

    private GradientDrawable btnOutlineBg(int strokeColor){
        GradientDrawable d=new GradientDrawable();
        d.setColor(SURFACE);
        d.setCornerRadius(dp(12));
        d.setStroke(dp(1.5f), strokeColor);
        return d;
    }

    private GradientDrawable btnTransparentBg(){
        GradientDrawable d=new GradientDrawable();
        d.setColor(0x00000000);
        d.setCornerRadius(dp(10));
        return d;
    }

    private GradientDrawable circleBg(int color){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(22));
        d.setShape(GradientDrawable.OVAL);
        return d;
    }

    private LinearLayout.LayoutParams matchWrap(){
        return new LinearLayout.LayoutParams(-1,-2);
    }

    private int dp(int v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}

    private void toast(String s){
        Toast t=Toast.makeText(this,s,Toast.LENGTH_LONG);
        t.show();
    }

    // ======== Paneles de horno ========

    private View ovenPanel(Oven oven){
        LinearLayout panel=card();

        // Header: nombre + ⚙ + ciclo
        LinearLayout head=new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setOrientation(LinearLayout.HORIZONTAL);
        panel.addView(head);
        
        TextView h=txt(oven.name.toUpperCase(Locale.getDefault()),18,ON_SURFACE,true);
        h.setLetterSpacing(0.05f);
        h.setOnClickListener(v->editOvenDialog(oven));
        head.addView(h,new LinearLayout.LayoutParams(0,-2,1));
        
        Button gear=iconButton("⚙",PRIMARY_LIGHT,PRIMARY);
        gear.setOnClickListener(v->ovenConfigDialog(oven));
        head.addView(gear);
        
        Button cycle=filledButton("Ciclo: "+Db.dur(oven.minutes),PRIMARY,ON_PRIMARY);
        cycle.setTextSize(12);
        cycle.setPadding(dp(14),dp(8),dp(14),dp(8));
        cycle.setOnClickListener(v->editCycle(oven));
        head.addView(cycle);

        // Detalles del horno
        Button details=outlinedButton(ovenDetails(oven),OUTLINE,ON_SURFACE_VARIANT);
        details.setTextSize(12);
        details.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        details.setPadding(dp(14),dp(10),dp(14),dp(10));
        LinearLayout.LayoutParams detp=matchWrap();detp.topMargin=dp(10);
        panel.addView(details,detp);
        details.setOnClickListener(v->editOvenDialog(oven));

        // Acciones: + TIRAR / YA EN MARCHA
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp=matchWrap();rp.topMargin=dp(10);panel.addView(row,rp);
        
        Button add=filledButton("+ Tirar",PRIMARY,ON_PRIMARY);
        row.addView(add,new LinearLayout.LayoutParams(0,dp(48),1));
        add.setOnClickListener(v->addPiece(oven));
        
        Button running=outlinedButton("Ya en marcha",PRIMARY,ON_SURFACE);
        LinearLayout.LayoutParams runp=new LinearLayout.LayoutParams(0,dp(48),1);runp.leftMargin=dp(8);
        row.addView(running,runp);
        running.setOnClickListener(v->addRunningDialog(oven));

        // Tiradas
        List<Piece> pieces=db.forOven(oven.id);
        if(pieces.isEmpty()){
            View empty=emptyStateView("Sin tiradas en este horno","Pulsa \"+ Tirar\" para crear la primera");
            empty.setPadding(0,dp(16),0,dp(8));
            panel.addView(empty);
        } else {
            for(Piece p:pieces) panel.addView(pieceCard(p,oven));
        }
        return panel;
    }

    private View emptyStateView(String title,String subtitle){
        LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.addView(txt(title,15,ON_SURFACE,true));
        TextView sub=txt(subtitle,13,ON_SURFACE_VARIANT,false);
        sub.setPadding(0,dp(4),0,0);
        v.addView(sub);
        return v;
    }

    private String ovenDetails(Oven o){
        StringBuilder sb=new StringBuilder();
        if(!o.temp.isEmpty()) sb.append(o.temp);
        if(!o.curve.isEmpty()) sb.append(sb.length()>0?" · ":"").append("Curva ").append(o.curve);
        if(!o.format.isEmpty()) sb.append(sb.length()>0?" · ":"").append(o.format);
        return sb.length()==0?"Temperatura, curva y formato (pulsa para definir)":sb.toString();
    }

    private String extras(Piece p){
        StringBuilder sb=new StringBuilder();
        if(p.temp!=null&&!p.temp.isEmpty()) sb.append(p.temp);
        if(p.curve!=null&&!p.curve.isEmpty()) sb.append(sb.length()>0?" · ":"").append("Curva ").append(p.curve);
        if(p.format!=null&&!p.format.isEmpty()) sb.append(sb.length()>0?" · ":"").append(p.format);
        return sb.toString();
    }

    private View pieceCard(Piece p,Oven oven){
        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14),dp(14),dp(14),dp(14));
        card.setBackground(cardBg(0xfff8fafc,0)); // Fondo ligeramente diferente
        card.setElevation(dp(1));
        LinearLayout.LayoutParams cp=matchWrap();cp.topMargin=dp(10);card.setLayoutParams(cp);

        String label=(p.description==null||p.description.trim().isEmpty())?p.label():p.description;
        TextView name=txt(label+"  "+dayFmt.format(new Date(p.start)),22,ON_SURFACE,true);
        name.setLetterSpacing(0.01f);
        card.addView(name);

        // Bloque de horas con negrita en valores
        String in="Entrada: "+timeFmt.format(new Date(p.start));
        String out="Salida prevista: "+timeFmt.format(new Date(p.end));
        String cyc="Ciclo: "+Db.dur(p.duration>0?p.duration:oven.minutes);
        String all=in+"\n"+out+"\n"+cyc;
        SpannableString times=new SpannableString(all);
        StyleSpan bold=new StyleSpan(android.graphics.Typeface.BOLD);
        int at=0;
        times.setSpan(bold,at+"Entrada: ".length(),at+in.length(),Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        at+=in.length()+1;
        times.setSpan(bold,at+"Salida prevista: ".length(),at+out.length(),Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        at+=out.length()+1;
        times.setSpan(bold,at+"Ciclo: ".length(),at+cyc.length(),Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        
        TextView tv=txt("",18,ON_SURFACE,false);
        tv.setText(times);
        tv.setLineSpacing(0,1.35f);
        tv.setPadding(0,dp(6),0,dp(4));card.addView(tv);

        String extra=extras(p);
        if(!extra.isEmpty()){
            TextView det=txt(extra,14,ACCENT_TEAL,false);
            det.setPadding(0,0,0,dp(8));card.addView(det);
        }

        // Progreso
        long now=System.currentTimeMillis();
        long total=Math.max(1,p.end-p.start), elapsed=Math.max(0,Math.min(total,now-p.start));
        int percent=(int)(elapsed*100/total);
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);bar.setProgress(percent);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(percent>=100?SUCCESS:PRIMARY));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(OUTLINE));
        card.addView(bar,new LinearLayout.LayoutParams(-1,dp(6)));

        boolean finished = now>=p.end;
        boolean soon = !finished && (p.end-now)<=5*60000L;
        int statusColor = finished?WARNING:(soon?ERROR:PRIMARY);
        String status = finished ? "Ciclo terminado · pendiente de recogida" : "Progreso: "+percent+"% · Restante: "+remaining(p.end-now);
        if(finished) card.setBackground(cardBg(0xfffef3c7,0)); // Amarillo suave
        else if(soon) card.setBackground(cardBg(0xfffef2f2,0)); // Rojo suave
        
        TextView st=txt(status,15,statusColor,true);
        st.setPadding(0,dp(8),0,dp(6));
        card.addView(st);

        // Acciones
        LinearLayout actions=new LinearLayout(this);actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp=matchWrap();alp.topMargin=dp(4);
        card.addView(actions,alp);
        
        Button edit=textButton("Editar",PRIMARY);
        actions.addView(edit,new LinearLayout.LayoutParams(0,dp(40),1));
        edit.setOnClickListener(v->editPiece(p,oven));
        
        Button done=filledButton("Recogida",SUCCESS,ON_PRIMARY);
        LinearLayout.LayoutParams donep=new LinearLayout.LayoutParams(0,dp(40),1);donep.leftMargin=dp(8);
        actions.addView(done,donep);
        done.setOnClickListener(v-> new AlertDialog.Builder(this).setTitle("¿Retirar esta tirada?")
            .setMessage("Pasará al historial con su ciclo, temperatura, curva y formato, y se cancelará su alarma.")
            .setNegativeButton("Cancelar",null)
            .setPositiveButton("Sí, recogida",(d,w)->{
                AlarmUtil.cancel(this,p.id);
                ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).cancel((int)p.id);
                RingService.stop(this);
                db.markDone(p.id); render();
            })
            .show());
        return card;
    }

    private void addOvenDialog(){
        EditText name=new EditText(this);name.setHint("Nombre del horno (ej. Horno 3)");
        name.setTextSize(16);
        name.setPadding(dp(12),dp(12),dp(12),dp(12));
        LinearLayout wrap=new LinearLayout(this);wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20),dp(8),dp(20),0);wrap.addView(name);
        
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Nuevo horno").setView(wrap)
            .setNegativeButton("Cancelar",null).setPositiveButton("Añadir",null).create();
        d.setOnShowListener(s->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String n=name.getText().toString().trim();
            if(n.isEmpty()){toast("Escribe un nombre para el horno.");return;}
            if(db.addOven(n,60)<0){toast("No se pudo guardar el horno. Inténtalo de nuevo.");return;}
            d.dismiss();render();
        }));
        d.show();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
    }

    private void editOvenDialog(Oven oven){
        LinearLayout wrap=new LinearLayout(this);wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20),dp(8),dp(20),0);
        
        EditText name=createInput(oven.name,"Nombre del horno");
        EditText temp=createInput(oven.temp,"Temperatura (ej. 180 ºC)");
        EditText curve=createInput(oven.curve,"Nombre de la curva (ej. Bizcocho)");
        EditText format=createInput(oven.format,"Formato (ej. 20 cm)");
        wrap.addView(name);wrap.addView(temp);wrap.addView(curve);wrap.addView(format);

        AlertDialog d=new AlertDialog.Builder(this).setTitle("Editar "+oven.name).setView(wrap)
            .setNegativeButton("Cancelar",null).setPositiveButton("Guardar",null).create();
        d.setOnShowListener(s->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String n=name.getText().toString().trim();
            if(n.isEmpty()){toast("El nombre no puede estar vacío.");return;}
            db.updateOven(oven.id,n,oven.minutes,
                temp.getText().toString().trim(),curve.getText().toString().trim(),format.getText().toString().trim(), oven.soundUri);
            AlarmUtil.rescheduleAll(this);
            d.dismiss();render();
        }));
        d.show();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
    }

    private EditText createInput(String text,String hint){
        EditText e=new EditText(this);
        e.setText(text);
        e.setHint(hint);
        e.setTextSize(15);
        e.setPadding(dp(12),dp(14),dp(12),dp(14));
        e.setBackground(inputBg());
        LinearLayout.LayoutParams lp=matchWrap();lp.topMargin=dp(8);
        e.setLayoutParams(lp);
        return e;
    }

    private GradientDrawable inputBg(){
        GradientDrawable d=new GradientDrawable();
        d.setColor(SURFACE);
        d.setCornerRadius(dp(10));
        d.setStroke(dp(1), OUTLINE);
        return d;
    }

    private void ovenConfigDialog(Oven oven){
        LinearLayout wrap=new LinearLayout(this);wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20),dp(8),dp(20),0);

        // Sonido personalizado
        TextView soundTitle=txt("Música personalizada para "+oven.name.toUpperCase(Locale.getDefault()),13,ON_SURFACE_VARIANT,true);
        soundTitle.setPadding(0,0,0,dp(4));wrap.addView(soundTitle);
        TextView soundDesc=txt("Si eliges un sonido, este horno usará su propio aviso. Si no, usará el sonido global.",12,ON_SURFACE_VARIANT,false);
        soundDesc.setPadding(0,0,0,dp(10));wrap.addView(soundDesc);
        
        Button ovenSound=outlinedButton("Sonido: "+ovenSoundName(oven),PRIMARY,ON_SURFACE);
        ovenSound.setOnClickListener(v->{
            currentOvenSound=oven;
            currentOvenSoundButton=ovenSound;
            currentOvenConfigDialog=null; // no guardamos el diálogo, lo cerraremos
            pickSound();
        });
        LinearLayout.LayoutParams osp=matchWrap();osp.topMargin=dp(4);
        wrap.addView(ovenSound,osp);

        // Botón probar aviso para este horno
        Button testOven=outlinedButton("Probar aviso de este horno",PRIMARY,ON_SURFACE);
        testOven.setOnClickListener(v->{
            sendBroadcast(new Intent(this,AlarmReceiver.class)
                .putExtra("piece_id",999999L)
                .putExtra("oven_id",oven.id)
                .putExtra("oven_name",oven.name)
                .putExtra("description","Prueba de aviso de "+oven.name)
                .putExtra("sound_uri", oven.soundUri));
        });
        LinearLayout.LayoutParams tlp=matchWrap();tlp.topMargin=dp(8);
        wrap.addView(testOven,tlp);

        // Separador
        View sep=new View(this);
        sep.setBackgroundColor(OUTLINE);
        LinearLayout.LayoutParams spp=matchWrap();spp.topMargin=dp(16);spp.bottomMargin=dp(16);spp.height=dp(1);
        wrap.addView(sep,spp);

        // Reiniciar contador
        Button reset=outlinedButton("Reiniciar contador de tiradas",WARNING,ON_SURFACE);
        LinearLayout.LayoutParams rp=matchWrap();rp.topMargin=dp(4);
        reset.setOnClickListener(v->{
            new AlertDialog.Builder(this).setTitle("Reiniciar el contador de "+oven.name)
                .setMessage("La próxima tirada de este horno volverá a ser la nº 1.\n\nNo se borra nada: las tiradas en curso y el historial se quedan como están.")
                .setNegativeButton("Cancelar",null)
                .setPositiveButton("Reiniciar",(d,w)->{
                    db.resetCounter(oven.id);
                    render();
                    toast("Contador de "+oven.name+" reiniciado. La próxima será la nº 1.");
                }).show();
        });
        wrap.addView(reset,rp);

        // Eliminar horno
        Button del=filledButton("Eliminar horno",ERROR,ON_PRIMARY);
        LinearLayout.LayoutParams delp=matchWrap();delp.topMargin=dp(10);
        del.setOnClickListener(v->deleteOvenDialog(oven));
        wrap.addView(del,delp);

        AlertDialog d=new AlertDialog.Builder(this).setTitle("Configuración de "+oven.name).setView(wrap)
            .setNegativeButton("Cerrar",null).create();
        d.show();
    }

    private String ovenSoundName(Oven oven){
        if(oven.soundUri!=null && !oven.soundUri.isEmpty()){
            // Es una URI de MediaStore (content://media/external/downloads/...)
            // Extraer el nombre de archivo de la URI
            try(android.database.Cursor c=getContentResolver().query(Uri.parse(oven.soundUri),null,null,null,null)){
                if(c!=null && c.moveToFirst()){
                    int i=c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if(i>=0 && c.getString(i)!=null) return c.getString(i)+" (propio)";
                }
            }catch(Exception ignored){}
            // Fallback: intentar parsear el nombre de la URI
            String uriStr=oven.soundUri;
            int lastSlash=uriStr.lastIndexOf('/');
            if(lastSlash>=0 && lastSlash<uriStr.length()-1){
                String name=uriStr.substring(lastSlash+1);
                if(name.contains(".")) name=name.substring(0,name.lastIndexOf('.'));
                return name+" (propio)";
            }
            return "Elegido (propio)";
        }
        return "Global";
    }

    private void deleteOvenDialog(Oven oven){
        boolean hasPieces=db.ovenHasPieces(oven.id);
        String msg = hasPieces
            ? "Este horno tiene tiradas guardadas. Si lo eliminas, se eliminarán también esas tiradas y sus alarmas. Esta acción no se puede deshacer."
            : "¿Eliminar este horno? Esta acción no se puede deshacer.";
        new AlertDialog.Builder(this).setTitle("Eliminar "+oven.name).setMessage(msg)
            .setNegativeButton("Cancelar",null)
            .setPositiveButton("Eliminar",(d,w)->{
                for(Piece p:db.forOven(oven.id)){
                    AlarmUtil.cancel(this,p.id);
                    ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).cancel((int)p.id);
                }
                db.deletePiecesOfOven(oven.id);
                db.deleteOven(oven.id);
                render();
            }).show();
    }

    private void editCycle(Oven oven){
        LinearLayout wrap=new LinearLayout(this);wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20),dp(8),dp(20),0);
        EditText[] f=addDurationInputs(wrap,oven.minutes);
        TextView warn=txt("Esto solo afecta a las tiradas nuevas. Las ya registradas conservan su hora de salida.",12,ON_SURFACE_VARIANT,false);
        warn.setPadding(0,dp(12),0,0);wrap.addView(warn);
        
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Duración del ciclo · "+oven.name).setView(wrap)
            .setNegativeButton("Cancelar",null).setPositiveButton("Guardar",null).create();
        d.setOnShowListener(s->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            long minutes=durationMinutes(f);
            if(minutes<=0){toast("El ciclo debe ser superior a cero.");return;}
            if(minutes>MAX_MINUTES){toast("Como máximo un año (365 días).");return;}
            db.setOvenMinutes(oven.id,(int)minutes);
            d.dismiss();render();
        }));
        d.show();
    }

    private void addPiece(Oven oven){
        if(oven.minutes<=0){toast("Configura primero la duración del ciclo del horno.");editCycle(oven);return;}
        long now=System.currentTimeMillis(), end=now+oven.minutes*60000L;
        long id=db.add(oven.id,now,end,"",oven.minutes,oven.temp,oven.curve,oven.format, oven.soundUri);
        if(id<0){toast("No se pudo guardar la tirada. Inténtalo de nuevo.");return;}
        boolean exact=AlarmUtil.schedule(this,
            new Piece(id,oven.id,now,end,"",oven.minutes,oven.temp,oven.curve,oven.format, oven.soundUri, false,0),oven.name, oven.soundUri);
        render();
        toast(exact?"Tirada guardada. Aviso a las "+fmt.format(new Date(end))+"."
                   :"Tirada guardada. El aviso será aproximado (faltan alarmas exactas).");
    }

    private void addRunningDialog(Oven oven){
        if(oven.minutes<=0){toast("Configura primero la duración del ciclo del horno.");editCycle(oven);return;}
        EditText desc=new EditText(this);desc.setHint("Descripción opcional (ej. bizcocho de la abuela)");
        desc.setTextSize(15);
        desc.setPadding(dp(12),dp(14),dp(12),dp(14));
        desc.setBackground(inputBg());
        
        LinearLayout wrap=new LinearLayout(this);wrap.setOrientation(LinearLayout.VERTICAL);wrap.setPadding(dp(20),dp(8),dp(20),0);
        wrap.addView(txt("Tiempo que le queda en el horno",13,ON_SURFACE_VARIANT,true));
        EditText[] f=addDurationInputs(wrap,Math.min(60,oven.minutes-1));
        LinearLayout.LayoutParams dlp=matchWrap();dlp.topMargin=dp(8);
        wrap.addView(desc,dlp);
        TextView note=txt("La hora de entrada se calcula hacia atrás con el ciclo de "+Db.dur(oven.minutes)+".",12,ON_SURFACE_VARIANT,false);
        note.setPadding(0,dp(8),0,0);wrap.addView(note);

        AlertDialog d=new AlertDialog.Builder(this).setTitle("Tirada ya en marcha · "+oven.name).setView(wrap)
            .setNegativeButton("Cancelar",null).setPositiveButton("Guardar",null).create();
        d.setOnShowListener(s->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            long remain=durationMinutes(f);
            if(remain<=0){toast("Indica cuánto tiempo le queda (más de cero).");return;}
            if(remain>=oven.minutes){toast("No puede quedar más tiempo que el ciclo completo ("+Db.dur(oven.minutes)+").");return;}
            long now=System.currentTimeMillis();
            long end=now+remain*60000L;
            long start=end-oven.minutes*60000L;
            String text=desc.getText().toString().trim();
            long id=db.add(oven.id,start,end,text,oven.minutes,oven.temp,oven.curve,oven.format, oven.soundUri);
            if(id<0){toast("No se pudo guardar la tirada. Inténtalo de nuevo.");return;}
            AlarmUtil.schedule(this,
                new Piece(id,oven.id,start,end,text,oven.minutes,oven.temp,oven.curve,oven.format, oven.soundUri, false,0),oven.name, oven.soundUri);
            d.dismiss();render();
            toast("Tirada guardada. Sale a las "+fmt.format(new Date(end))+".");
        }));
        d.show();
    }

    private static final long MAX_MINUTES=365*1440;

    private EditText[] addDurationInputs(LinearLayout parent,int total){
        EditText days=numField(total/1440), hours=numField((total%1440)/60), mins=numField(total%60);
        LinearLayout row=new LinearLayout(this);
        row.addView(fieldColumn("Días",days),new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(0,-2,1);hp.leftMargin=dp(8);
        row.addView(fieldColumn("Horas",hours),hp);
        LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(0,-2,1);mp.leftMargin=dp(8);
        row.addView(fieldColumn("Min",mins),mp);
        parent.addView(row);
        return new EditText[]{days,hours,mins};
    }
    
    private LinearLayout fieldColumn(String label,EditText field){
        LinearLayout col=new LinearLayout(this);col.setOrientation(LinearLayout.VERTICAL);
        TextView t=txt(label,12,ON_SURFACE_VARIANT,true);t.setPadding(dp(4),0,0,dp(4));col.addView(t);col.addView(field);
        return col;
    }
    
    private EditText numField(int value){
        EditText e=new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setSelectAllOnFocus(true);
        e.setText(String.valueOf(value));
        e.setTextSize(16);
        e.setPadding(dp(12),dp(14),dp(12),dp(14));
        e.setBackground(inputBg());
        return e;
    }
    
    private long durationMinutes(EditText[] f){
        try{
            return Long.parseLong(f[0].getText().toString().trim().isEmpty()?"0":f[0].getText().toString().trim())*1440L
                 + Long.parseLong(f[1].getText().toString().trim().isEmpty()?"0":f[1].getText().toString().trim())*60L
                 + Long.parseLong(f[2].getText().toString().trim().isEmpty()?"0":f[2].getText().toString().trim());
        } catch(NumberFormatException ex){
            return MAX_MINUTES+1;
        }
    }

    private void editPiece(Piece p,Oven oven){
        final int duration=p.duration>0?p.duration:oven.minutes;
        Calendar cal=Calendar.getInstance();cal.setTimeInMillis(p.start);
        EditText desc=new EditText(this);desc.setSingleLine(false);
        desc.setHint("Descripción opcional de la pieza o prueba");
        desc.setText(p.description==null?"":p.description);
        desc.setTextSize(15);
        desc.setPadding(dp(12),dp(14),dp(12),dp(14));
        desc.setBackground(inputBg());
        
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(dp(20),dp(8),dp(20),0);
        layout.addView(txt("Fecha y hora de entrada",13,ON_SURFACE_VARIANT,true));
        LinearLayout.LayoutParams dlp=matchWrap();dlp.topMargin=dp(4);
        layout.addView(desc,dlp);
        
        final Calendar selected=(Calendar)cal.clone();
        Button date=outlinedButton(fmt.format(cal.getTime()),PRIMARY,ON_SURFACE);
        LinearLayout.LayoutParams datep=matchWrap();datep.topMargin=dp(10);
        layout.addView(date,datep);
        date.setOnClickListener(v-> new DatePickerDialog(this,(view,y,mo,day)->{
            selected.set(Calendar.YEAR,y);selected.set(Calendar.MONTH,mo);selected.set(Calendar.DAY_OF_MONTH,day);
            date.setText(fmt.format(selected.getTime()));
            new TimePickerDialog(this,(tv,hh,mm)->{
                selected.set(Calendar.HOUR_OF_DAY,hh);selected.set(Calendar.MINUTE,mm);selected.set(Calendar.SECOND,0);
                date.setText(fmt.format(selected.getTime()));
            },selected.get(Calendar.HOUR_OF_DAY),selected.get(Calendar.MINUTE),true).show();
        },selected.get(Calendar.YEAR),selected.get(Calendar.MONTH),selected.get(Calendar.DAY_OF_MONTH)).show());
        
        TextView note=txt("Datos de la tirada: "+p.details()+". La salida se recalcula con esa misma duración.",12,ON_SURFACE_VARIANT,false);
        note.setPadding(0,dp(10),0,0);layout.addView(note);

        AlertDialog d=new AlertDialog.Builder(this).setTitle("Editar tirada · "+oven.name).setView(layout)
            .setNegativeButton("Cancelar",null).setPositiveButton("Guardar",null).create();
        d.setOnShowListener(s->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            long start=selected.getTimeInMillis();
            if(start>System.currentTimeMillis()+60000){toast("La fecha de entrada no puede estar en el futuro.");return;}
            long end=start+duration*60000L;
            String text=desc.getText().toString().trim();
            db.updatePiece(p.id,start,end,text);
            AlarmUtil.cancel(this,p.id);
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).cancel((int)p.id);
            if(!p.done && end>System.currentTimeMillis())
                AlarmUtil.schedule(this,
                    new Piece(p.id,oven.id,start,end,text,duration,p.temp,p.curve,p.format, p.soundUri, false,p.numero),oven.name, p.soundUri);
            d.dismiss();render();
        }));
        d.show();
    }

    private String remaining(long ms){
        if(ms<=0) return "00:00:00";
        long s=ms/1000;
        return String.format(Locale.getDefault(),"%02d:%02d:%02d",s/3600,(s%3600)/60,s%60);
    }
}