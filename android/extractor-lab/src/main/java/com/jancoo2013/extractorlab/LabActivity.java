// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import android.app.Activity;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.ui.PlayerView;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class LabActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicLong generation = new AtomicLong();
    private Future<?> pending;
    private ExoPlayer player;
    private LinearLayout results, formats;
    private TextView status, playback, diagnostic;
    private EditText query, id;
    private Button search, inspect;
    private boolean busy;
    private boolean stopped;
    private boolean firstFrame;
    private ScrollView scroll;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LabProvider.init();
        player = new ExoPlayer.Builder(this).build();
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        player.addListener(new Player.Listener() {
            @Override public void onRenderedFirstFrame() {
                firstFrame = true;
                if (playback != null) playback.append(" / первый кадр: да");
            }
            @Override public void onEvents(Player p, Player.Events events) {
                if (playback == null) return;
                playback.setText(p.getPlayerError() != null ? "Ошибка плеера: "+p.getPlayerError().getErrorCodeName()
                    : "Видео: "+p.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_VIDEO)
                    +" / звук: "+p.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_AUDIO)
                    +" / "+p.getVideoSize().width+" × "+p.getVideoSize().height
                    +" / первый кадр: "+(firstFrame ? "да" : "нет")
                    +" / "+(p.isPlaying() ? "играет" : p.getPlaybackState()==Player.STATE_BUFFERING ? "буферизация" : "пауза/стоп"));
            }
        });
        scroll = new ScrollView(this);
        LinearLayout root = column();
        int margin = Math.round(16 * getResources().getDisplayMetrics().density);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
            v.setPadding(bars.left + margin, bars.top + margin, bars.right + margin, bars.bottom + margin);
            return insets;
        });
        scroll.addView(root);
        setContentView(scroll);
        root.requestApplyInsets();
        addText(root, "Extractor Lab 0.3.2 · NewPipeExtractor v0.27.1");
        addText(root, "Отдельный эксперимент без API-ключа и аккаунта. Поиск и диагностика потоков. Тест обычных публичных видео.");
        query = new EditText(this);
        query.setHint("Поисковый запрос");
        query.setSingleLine(true);
        query.setSaveEnabled(false);
        root.addView(query);
        search = button(root, "Найти", () -> startSearch());
        status = addText(root, "Готово к проверке");
        diagnostic = addText(root, "Диагностика: —");
        button(root, "Отменить / остановить", () -> { cancel(); player.stop(); formats.removeAllViews(); status.setText("Отменено"); diagnostic.setText("Диагностика: отменено"); });
        results = column();
        id = new EditText(this); id.setHint("ID видео (11 символов)"); id.setSingleLine(true); id.setSaveEnabled(false);
        root.addView(id);
        inspect = button(root, "Проверить потоки", () -> startInspect());
        button(root, "Проверить CC-ролик из тестов", () -> {
            if (busy) return;
            id.setText(PlaybackEligibility.RECORDED_CC_TEST_ID); startInspect();
        });
        formats = column(); root.addView(formats);
        PlayerView view = new PlayerView(this);
        view.setPlayer(player);
        root.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            Math.round(220 * getResources().getDisplayMetrics().density)));
        playback = addText(root,"Плеер готов");
        addText(root, "Результаты поиска");
        root.addView(results);
    }

    private LinearLayout column() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setSaveEnabled(false);
        return box;
    }
    private TextView addText(LinearLayout parent, String label) {
        TextView view = new TextView(this); view.setText(label); view.setPadding(0,8,0,8); parent.addView(view); return view;
    }
    private Button button(LinearLayout parent, String label, Runnable action) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false); b.setOnClickListener(v -> action.run()); parent.addView(b); return b;
    }
    private void setBusy(boolean value) {
        busy=value; search.setEnabled(!value); inspect.setEnabled(!value);
    }
    private void cancel() {
        generation.incrementAndGet();
        if (pending != null) pending.cancel(true);
        pending=null; setBusy(false);
    }
    private <T> void runRequest(Callable<T> action, java.util.function.Consumer<T> render) {
        if (busy || stopped) return;
        hideKeyboard(); firstFrame=false;
        player.stop(); setBusy(true); status.setText("Запрос…"); diagnostic.setText("Диагностика: запрос выполняется");
        long ticket=generation.incrementAndGet();
        pending=worker.submit(() -> {
            LabProvider.Result<T> result = LabProvider.runDiagnostic(action, () -> generation.get()!=ticket);
            runOnUiThread(() -> {
                if (generation.get()!=ticket || stopped || isDestroyed()) return;
                setBusy(false); pending=null; diagnostic.setText(result.diagnostic());
                if (result.error()!=null) status.setText("Ошибка: "+result.error());
                else render.accept(result.value());
            });
        });
    }
    private void hideKeyboard() {
        android.view.View focused = getCurrentFocus();
        if (focused != null) {
            android.view.inputmethod.InputMethodManager imm = getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (imm != null) imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
            focused.clearFocus();
        }
    }
    private void startSearch() {
        String q=query.getText().toString().trim();
        if (q.isEmpty() || q.length()>200) { status.setText("Запрос: 1–200 символов"); return; }
        results.removeAllViews(); formats.removeAllViews();
        runRequest(() -> LabProvider.search(q), result -> {
            String counts = "\nПолучено элементов: " + result.total() + "; видео: " + result.videos()
                + "; ошибок разбора: " + result.errors()
                + (result.firstError() == null ? "" : " (" + result.firstError() + ")");
            status.setText((result.hits().isEmpty() && result.errors() > 0
                ? "Ошибка разбора результатов" : "Найдено: " + result.hits().size()) + counts);
            for (LabProvider.Hit hit:result.hits()) {
                button(results, hit.title()+"\n"+hit.channel(), () -> {
                    if (busy) return;
                    id.setText(hit.id()); startInspect();
                });
            }
        });
    }
    private void startInspect() {
        String videoId=id.getText().toString().trim();
        if (!NetworkPolicy.validId(videoId)) { status.setText("Нужен ID из 11 символов"); return; }
        formats.removeAllViews();
        scroll.smoothScrollTo(0,0);
        runRequest(() -> LabProvider.inspect(videoId), info -> {
            status.setText(info.summary()+"\nПодходящих вариантов: "+info.candidates().size()
                + (info.candidates().isEmpty() ? "" : "\nНажми кнопку качества ниже."));
            for (LabProvider.Candidate c:info.candidates()) {
                button(formats,c.label(),() -> {
                    if (busy || !videoId.equals(id.getText().toString().trim())) {
                        status.setText("Не меняй ID после проверки."); return;
                    }
                    play(c);
                });
            }
        });
    }
    private void play(LabProvider.Candidate c) {
        if (!NetworkPolicy.mediaUrl(c.video()) || (c.audio()!=null && !NetworkPolicy.mediaUrl(c.audio()))) return;
        firstFrame=false;
        player.stop(); player.clearMediaItems();
        ProgressiveMediaSource.Factory factory = new ProgressiveMediaSource.Factory(MediaHttp.factory(true));
        MediaSource v = factory.createMediaSource(MediaItem.fromUri(c.video()));
        if (c.audio()!=null) player.setMediaSource(new MergingMediaSource(true,true,v,factory.createMediaSource(MediaItem.fromUri(c.audio()))));
        else player.setMediaSource(v);
        player.prepare(); player.play();
        playback.post(() -> scroll.smoothScrollTo(0, playback.getBottom() - scroll.getHeight()));
    }
    @Override public void onStart() { super.onStart(); stopped=false; }
    @Override public void onStop() {
        stopped=true; cancel(); player.pause(); formats.removeAllViews();
        super.onStop();
    }
    @Override public void onDestroy() {
        worker.shutdownNow(); player.release(); super.onDestroy();
    }
}
