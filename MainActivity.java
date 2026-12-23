package com.stargamex.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.MediaRecorder;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.Toast;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_AUDIO = 41, REQ_FILES = 42, REQ_NOTIFICATIONS = 43;
    private static final String CHANNEL = "sgx_music_recognition";
    private WebView web;
    private MediaRecorder recorder;
    private File audioFile;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ValueCallback<Uri[]> fileCallback;
    private boolean pendingRecognition = false;
    private MediaSession mediaSession;
    private String mediaTitle = "Star Game X";
    private String mediaArtist = "Player de música";
    private long mediaDuration = 0;
    private long mediaPosition = 0;
    private boolean mediaPlaying = false;
    private boolean serviceStarted = false;
    private String shownKey = "";
    private static final String PLAYER_CHANNEL = "sgx_player";
    private final android.content.BroadcastReceiver mediaReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { handleIntent(intent); }
    };
    private static final String ACTION_MEDIA_PLAY = "com.stargamex.player.MEDIA_PLAY";
    private static final String ACTION_MEDIA_PAUSE = "com.stargamex.player.MEDIA_PAUSE";
    private static final String ACTION_MEDIA_NEXT = "com.stargamex.player.MEDIA_NEXT";
    private static final String ACTION_MEDIA_PREVIOUS = "com.stargamex.player.MEDIA_PREVIOUS";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF0A0420);
        getWindow().setNavigationBarColor(0xFF08031C);
        web = new WebView(this);
        web.setBackgroundColor(0xFF0A0420);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true); ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true); ws.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "StarGameX");
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                try { startActivityForResult(params.createIntent(), REQ_FILES); return true; }
                catch (Exception e) { fileCallback = null; return false; }
            }
        });
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(0xFF0A0420);
        root.addView(web);
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return android.view.WindowInsets.CONSUMED;
        });
        setContentView(root);
        web.loadUrl("file:///android_asset/index.html");
        createChannel();
        createMediaSession();
        android.content.IntentFilter filter = new android.content.IntentFilter();
        filter.addAction(ACTION_MEDIA_PLAY); filter.addAction(ACTION_MEDIA_PAUSE);
        filter.addAction(ACTION_MEDIA_NEXT); filter.addAction(ACTION_MEDIA_PREVIOUS);
        androidx.core.content.ContextCompat.registerReceiver(this, mediaReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
        handler.postDelayed(this::offerTile, 4000);
        handleIntent(getIntent());
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
    }

    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); handleIntent(intent); }
    private void handleIntent(Intent i) {
        if (i == null) return;
        String action = i.getAction();
        if (ACTION_MEDIA_PLAY.equals(action)) { sendPlayerCommand("play"); return; }
        if (ACTION_MEDIA_PAUSE.equals(action)) { sendPlayerCommand("pause"); return; }
        if (ACTION_MEDIA_NEXT.equals(action)) { sendPlayerCommand("next"); return; }
        if (ACTION_MEDIA_PREVIOUS.equals(action)) { sendPlayerCommand("previous"); return; }
        if (RecognizeTileService.ACTION_RECOGNIZE.equals(action) || i.getBooleanExtra("recognize", false)) {
            handler.postDelayed(this::startRecognition, 700);
        }
        if (i.hasExtra("recognized_title")) {
            String title=i.getStringExtra("recognized_title"), artist=i.getStringExtra("recognized_artist"), link=i.getStringExtra("recognized_link");
            final String json;
            try { JSONObject o=new JSONObject(); o.put("title",title);o.put("artist",artist);o.put("song_link",link);json=o.toString(); }
            catch(Exception e){return;}
            handler.postDelayed(()->web.evaluateJavascript("window.sgAndroidRecognitionResult && window.sgAndroidRecognitionResult("+JSONObject.quote(json)+")",null),900);
        }
    }

    private void offerTile() {
        if (Build.VERSION.SDK_INT < 33 || getSharedPreferences("sgx",MODE_PRIVATE).getBoolean("tile_offered", false)) return;
        getSystemService(android.app.StatusBarManager.class).requestAddTileService(
            new android.content.ComponentName(this, RecognizeTileService.class), "Reconhecer música",
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile_recognize), getMainExecutor(),
            result -> { if (result < 1000) getSharedPreferences("sgx",MODE_PRIVATE).edit().putBoolean("tile_offered", true).apply(); });
    }

    private void startRecognition() {
        if (recorder != null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingRecognition=true; requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO); return;
        }
        String token=getSharedPreferences("sgx",MODE_PRIVATE).getString("audd_token", "");
        if (token.isEmpty()) { askForToken(); return; }
        Toast.makeText(this,"Ouvindo por alguns segundos…",Toast.LENGTH_SHORT).show();
        try {
            audioFile=File.createTempFile("sgx-recognition-", ".m4a", getCacheDir());
            if (Build.VERSION.SDK_INT >= 31) recorder=new MediaRecorder(this); else recorder=new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(44100); recorder.setAudioEncodingBitRate(96000);
            recorder.setOutputFile(audioFile.getAbsolutePath()); recorder.prepare(); recorder.start();
            handler.postDelayed(this::stopAndRecognize, 11000);
        } catch(Exception e) { releaseRecorder(); Toast.makeText(this,"Não foi possível iniciar o microfone.",Toast.LENGTH_LONG).show(); }
    }

    private void stopAndRecognize() {
        try { if(recorder!=null) recorder.stop(); } catch(Exception ignored) {}
        releaseRecorder();
        String token=getSharedPreferences("sgx",MODE_PRIVATE).getString("audd_token", "");
        if(audioFile==null || !audioFile.exists() || audioFile.length()<1000) { showStatus("Não foi possível captar áudio suficiente."); return; }
        showStatus("Áudio captado. Identificando música…");
        worker.execute(()->{
            try {
                String boundary="----StarGameX"+System.currentTimeMillis();
                HttpURLConnection c=(HttpURLConnection)new URL("https://api.audd.io/").openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(20000); c.setReadTimeout(30000);
                c.setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary);
                try(DataOutputStream out=new DataOutputStream(c.getOutputStream())) {
                    writeField(out,boundary,"api_token",token);
                    writeField(out,boundary,"return","apple_music,spotify");
                    out.writeBytes("--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"clip.m4a\"\r\nContent-Type: audio/mp4\r\n\r\n");
                    try(FileInputStream in=new FileInputStream(audioFile)){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);}
                    out.writeBytes("\r\n--"+boundary+"--\r\n"); out.flush();
                }
                int code=c.getResponseCode(); BufferedReader br=new BufferedReader(new InputStreamReader(code>=200&&code<300?c.getInputStream():c.getErrorStream()));
                StringBuilder body=new StringBuilder();String line;while((line=br.readLine())!=null)body.append(line);br.close();c.disconnect();
                JSONObject response=new JSONObject(body.toString()); JSONObject result=response.optJSONObject("result");
                if(!"success".equals(response.optString("status")) || result==null) { showStatus("Não encontramos essa música. Tente novamente mais perto do som."); return; }
                String title=result.optString("title","Música identificada"), artist=result.optString("artist","Artista desconhecido"), link=result.optString("song_link","");
                notifyResult(title,artist,link);
                JSONObject data=new JSONObject();data.put("title",title);data.put("artist",artist);data.put("song_link",link);
                String json=data.toString();handler.post(()->web.evaluateJavascript("window.sgAndroidRecognitionResult && window.sgAndroidRecognitionResult("+JSONObject.quote(json)+")",null));
            } catch(Exception e) { showStatus("Falha no reconhecimento. Confira a internet e sua chave AudD."); }
            finally { if(audioFile!=null) audioFile.delete(); audioFile=null; }
        });
    }
    private void writeField(DataOutputStream out,String boundary,String name,String value)throws Exception {
        out.writeBytes("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+name+"\"\r\n\r\n"+value+"\r\n");
    }
    private void releaseRecorder(){ if(recorder!=null){try{recorder.release();}catch(Exception ignored){}recorder=null;} }
    private void showStatus(String msg){handler.post(()->{Toast.makeText(this,msg,Toast.LENGTH_LONG).show(); if(web!=null)web.evaluateJavascript("(function(){var e=document.getElementById('sgRecognitionStatus');if(e)e.textContent="+JSONObject.quote(msg)+"})()",null);});}
    private void askForToken(){
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint("Chave AudD");
        new AlertDialog.Builder(this).setTitle("Configurar reconhecimento").setMessage("Informe sua chave AudD. Você pode salvar a chave também em Configurações no player.").setView(input)
            .setNegativeButton("Cancelar",(d,w)->{}).setPositiveButton("Salvar e ouvir",(d,w)->{String t=input.getText().toString().trim();if(!t.isEmpty()){getSharedPreferences("sgx",MODE_PRIVATE).edit().putString("audd_token",t).apply();startRecognition();}}).show();
    }
    private void notifyResult(String title,String artist,String link){
        Intent i=new Intent(this,MainActivity.class);i.setAction("com.stargamex.player.ADD_RECOGNIZED");i.putExtra("recognized_title",title);i.putExtra("recognized_artist",artist);i.putExtra("recognized_link",link);i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi=PendingIntent.getActivity(this,7,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b=new NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("Star Game X: música reconhecida").setContentText(title+" — "+artist).setStyle(new NotificationCompat.BigTextStyle().bigText(title+" — "+artist+". Toque para procurar uma versão disponível e adicionar à biblioteca.")).setContentIntent(pi).addAction(android.R.drawable.ic_input_add,"Ver e adicionar",pi).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_DEFAULT);
        try { NotificationManagerCompat.from(this).notify(2025,b.build()); } catch(SecurityException ignored) {}
    }
    private void createMediaSession() {
        mediaSession = new MediaSession(this, "StarGameXPlayer");
        mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { sendPlayerCommand("play"); }
            @Override public void onPause() { sendPlayerCommand("pause"); }
            @Override public void onSkipToNext() { sendPlayerCommand("next"); }
            @Override public void onSkipToPrevious() { sendPlayerCommand("previous"); }
            @Override public void onSeekTo(long pos) { handler.post(() -> { if (web != null) web.evaluateJavascript("window.sgNativeSeek && window.sgNativeSeek(" + pos + ")", null); }); }
        });
        mediaSession.setActive(true);
        updateMediaSessionState();
    }

    private void sendPlayerCommand(String command) {
        handler.post(() -> { if (web != null) web.evaluateJavascript("window.sgNativeCommand && window.sgNativeCommand(" + JSONObject.quote(command) + ")", null); });
    }

    private PendingIntent mediaIntent(String action, int requestCode) {
        Intent intent = new Intent(this, MainActivity.class).setAction(action).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent buttonIntent(String action, int requestCode) {
        Intent intent = new Intent(action).setPackage(getPackageName());
        return PendingIntent.getBroadcast(this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void updateMediaSessionState() {
        if (mediaSession == null) return;
        mediaSession.setMetadata(new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, mediaTitle)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, mediaArtist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, mediaDuration)
            .build());
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE |
            PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO;
        mediaSession.setPlaybackState(new PlaybackState.Builder()
            .setActions(actions)
            .setState(mediaPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, mediaPosition, mediaPlaying ? 1f : 0f)
            .build());
        // So mostra o player depois que uma musica toca, e so redesenha quando algo muda.
        if (!serviceStarted && !mediaPlaying) return;
        String key = mediaTitle + "|" + mediaArtist + "|" + mediaPlaying + "|" + mediaDuration;
        if (key.equals(shownKey)) return;
        shownKey = key;
        try {
            NotificationCompat.Builder b = new NotificationCompat.Builder(this, PLAYER_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(mediaTitle).setContentText(mediaArtist)
                .setContentIntent(mediaIntent(Intent.ACTION_MAIN, 20))
                .setOngoing(mediaPlaying).setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_media_previous, "Anterior", buttonIntent(ACTION_MEDIA_PREVIOUS, 21))
                .addAction(mediaPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                    mediaPlaying ? "Pausar" : "Reproduzir",
                    buttonIntent(mediaPlaying ? ACTION_MEDIA_PAUSE : ACTION_MEDIA_PLAY, 22))
                .addAction(android.R.drawable.ic_media_next, "Próxima", buttonIntent(ACTION_MEDIA_NEXT, 23))
                .setStyle(new androidx.media.app.NotificationCompat.MediaStyle().setShowActionsInCompactView(0,1,2)
                    .setMediaSession(android.support.v4.media.session.MediaSessionCompat.Token.fromToken(mediaSession.getSessionToken())));
            if (!serviceStarted) {
                PlaybackService.notification = b.build();
                androidx.core.content.ContextCompat.startForegroundService(this, new Intent(this, PlaybackService.class));
                serviceStarted = true;
            } else {
                PlaybackService.notification = b.build();
                NotificationManagerCompat.from(this).notify(2026, PlaybackService.notification);
            }
        } catch (Exception ignored) { }
    }

    private void createChannel(){if(Build.VERSION.SDK_INT>=26){NotificationChannel ch=new NotificationChannel(CHANNEL,"Reconhecimento de músicas",NotificationManager.IMPORTANCE_DEFAULT);getSystemService(NotificationManager.class).createNotificationChannel(ch);NotificationChannel p=new NotificationChannel(PLAYER_CHANNEL,"Player",NotificationManager.IMPORTANCE_LOW);p.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);getSystemService(NotificationManager.class).createNotificationChannel(p);}}

    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] results){super.onRequestPermissionsResult(requestCode,permissions,results);if(requestCode==REQ_AUDIO){if(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED&&pendingRecognition){pendingRecognition=false;startRecognition();}else{pendingRecognition=false;showStatus("Permissão de microfone não concedida.");}}}
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){super.onActivityResult(requestCode,resultCode,data);if(requestCode==REQ_FILES&&fileCallback!=null){Uri[] result=WebChromeClient.FileChooserParams.parseResult(resultCode,data);fileCallback.onReceiveValue(result);fileCallback=null;}}
    @Override public void onBackPressed(){if(web!=null&&web.canGoBack())web.goBack();else moveTaskToBack(true);}
    @Override protected void onDestroy(){try{unregisterReceiver(mediaReceiver);}catch(Exception ignored){}stopService(new Intent(this,PlaybackService.class));NotificationManagerCompat.from(this).cancel(2026);releaseRecorder();worker.shutdownNow();if(web!=null)web.destroy();if(mediaSession!=null){mediaSession.setActive(false);mediaSession.release();mediaSession=null;}super.onDestroy();}

    public class Bridge {
        @JavascriptInterface public void saveAuddToken(String token){if(token!=null&&!token.trim().isEmpty())getSharedPreferences("sgx",MODE_PRIVATE).edit().putString("audd_token",token.trim()).apply();}
        @JavascriptInterface public void startRecognition(){runOnUiThread(()->MainActivity.this.startRecognition());}
        @JavascriptInterface public void updateMedia(String title, String artist, double durationSeconds, double positionSeconds, boolean playing) {
            runOnUiThread(() -> {
                mediaTitle = title == null ? "Star Game X" : title;
                mediaArtist = artist == null ? "Artista" : artist;
                mediaDuration = (long)(Math.max(0, durationSeconds) * 1000);
                mediaPosition = (long)(Math.max(0, positionSeconds) * 1000);
                mediaPlaying = playing;
                updateMediaSessionState();
            });
        }
        @JavascriptInterface public void updatePlayback(double positionSeconds, double durationSeconds, boolean playing) {
            runOnUiThread(() -> {
                mediaPosition = (long)(Math.max(0, positionSeconds) * 1000);
                if (durationSeconds > 0) mediaDuration = (long)(durationSeconds * 1000);
                mediaPlaying = playing;
                updateMediaSessionState();
            });
        }
    }
}
