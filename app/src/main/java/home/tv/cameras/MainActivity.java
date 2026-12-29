package home.tv.cameras;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;
import org.videolan.libvlc.*;
import org.videolan.libvlc.util.VLCVideoLayout;

/** A deliberately small, D-pad-first camera viewer. No launcher or system modifications. */
public class MainActivity extends Activity {
  private static final int BG = Color.rgb(10, 18, 31),
      PANEL = Color.rgb(22, 36, 55),
      TEXT = Color.rgb(245, 248, 252),
      MUTED = Color.rgb(159, 178, 201),
      ACCENT = Color.rgb(168, 230, 207),
      FOCUS = Color.rgb(255, 219, 112);
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final ScheduledExecutorService video = Executors.newSingleThreadScheduledExecutor();
  private final Map<MediaPlayer, String> videoHealth = new ConcurrentHashMap<>();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final List<MediaPlayer> players = new ArrayList<>();
  private final List<NvrClient.Channel> channels = new ArrayList<>();
  private Map<Integer, Integer> cameraRanks = Map.of();
  private JSONObject config;
  private NvrClient client;
  private LibVLC vlc;
  private LinearLayout page, body;
  private TextView status;
  private FrameLayout root;
  private View liveVideoFocus;
  private String model = "Recorder", screen = "live", returnScreen = "live";
  private int pageIndex = 0;
  private volatile int generation = 0;
  private volatile boolean active = true, paused = false;
  private boolean loading = false;
  private NvrClient.Channel selectedChannel, playingCamera;
  private NvrClient.Clip playingClip;
  private Instant playbackStart;
  private long playedMs = 0, startedAt = -1;
  private ZoneId zone = ZoneId.systemDefault();
  private LocalDate recordingDay = LocalDate.now(zone);
  private DateTimeFormatter time =
      DateTimeFormatter.ofPattern("h:mm a", Locale.forLanguageTag("ar")).withZone(zone);
  private final DateTimeFormatter day =
      DateTimeFormatter.ofPattern("EEE, d MMM", Locale.forLanguageTag("ar"));
  private final List<NvrClient.Clip> clips = new ArrayList<>();
  private String searchId;
  private int offset;
  private boolean more;

  @Override
  protected void attachBaseContext(Context base) {
    android.content.res.Configuration configuration =
        new android.content.res.Configuration(base.getResources().getConfiguration());
    Locale arabic = Locale.forLanguageTag("ar");
    configuration.setLocale(arabic);
    configuration.setLayoutDirection(arabic);
    super.attachBaseContext(base.createConfigurationContext(configuration));
  }

  private String cameraLabel(NvrClient.Channel camera) {
    return camera.label().equals("Camera " + camera.number)
        ? getString(R.string.camera_name, camera.number)
        : camera.label();
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    cameraRanks = CameraOrder.load(getFilesDir().toPath().resolve("camera-order.csv"));
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    vlc =
        new LibVLC(
            this,
            new ArrayList<>(
                Arrays.asList(
                    "--quiet", "--no-video-title-show", "--rtsp-tcp", "--network-caching=600")));
    try {
      config = new SettingsStore(this).load();
    } catch (Exception e) {
      config = null;
    }
    if (config == null) showSetup();
    else {
      configure();
      loadChannels();
    }
  }

  private void configure() {
    try {
      zone = ZoneId.of(config.optString("timezone", ZoneId.systemDefault().getId()));
    } catch (DateTimeException e) {
      zone = ZoneId.systemDefault();
    }
    time = DateTimeFormatter.ofPattern("h:mm a", Locale.forLanguageTag("ar")).withZone(zone);
    recordingDay = LocalDate.now(zone);
    client =
        new NvrClient(
            config.optString("host"),
            config.optInt("httpPort", 80),
            config.optInt("rtspPort", 554),
            config.optString("username"),
            config.optString("password"),
            zone);
  }

  private int dp(float v) {
    return (int) (getResources().getDisplayMetrics().density * v + .5f);
  }

  private GradientDrawable bg(int color, int stroke, int width) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(12));
    if (width > 0) d.setStroke(dp(width), stroke);
    return d;
  }

  private TextView text(String value, int size, int color) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setGravity(Gravity.START);
    t.setTextDirection(View.TEXT_DIRECTION_LOCALE);
    t.setFontFeatureSettings("tnum");
    return t;
  }

  private void selectStyle(View v, boolean focused) {
    v.setBackground(
        bg(
            focused ? Color.rgb(39, 53, 69) : PANEL,
            focused ? FOCUS : Color.rgb(48, 66, 87),
            focused ? 4 : 1));
    v.setElevation(dp(focused ? 8 : 0));
  }

  private TextView button(String label, Runnable click) {
    TextView b = text(label, 18, TEXT);
    b.setGravity(Gravity.CENTER);
    b.setTypeface(null, Typeface.BOLD);
    b.setPadding(dp(22), dp(12), dp(22), dp(12));
    b.setFocusable(true);
    b.setClickable(true);
    b.setMinHeight(dp(50));
    selectStyle(b, false);
    b.setOnFocusChangeListener((v, f) -> selectStyle(v, f));
    b.setOnClickListener(v -> click.run());
    return b;
  }

  private void addButton(LinearLayout row, String label, Runnable action) {
    TextView b = button(label, action);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
    p.setMargins(0, 0, dp(10), 0);
    row.addView(b, p);
  }

  private LinearLayout row() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.HORIZONTAL);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private void reset(String title, String subtitle, boolean nav) {
    generation++;
    releasePlayers();
    liveVideoFocus = null;
    root = new FrameLayout(this);
    root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    root.setBackgroundColor(BG);
    setContentView(root);
    page = new LinearLayout(this);
    page.setOrientation(LinearLayout.VERTICAL);
    page.setPadding(dp(32), dp(20), dp(32), dp(18));
    root.addView(page, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout top = row();
    LinearLayout heading = new LinearLayout(this);
    heading.setOrientation(LinearLayout.VERTICAL);
    TextView h = text(title, 31, TEXT);
    h.setTypeface(null, Typeface.BOLD);
    heading.addView(h);
    status = text(subtitle, 14, MUTED);
    status.setPadding(0, dp(4), 0, dp(12));
    heading.addView(status);
    top.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
    if (nav) {
      addButton(
          top,
          getString(R.string.live),
          () -> {
            screen = "live";
            showLive();
          });
      addButton(
          top,
          getString(R.string.recordings),
          () -> {
            screen = "recordings";
            showRecordings();
          });
      addButton(top, getString(R.string.connection), this::showSetup);
    }
    page.addView(top);
    body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    page.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
  }

  private EditText input(LinearLayout parent, String label, String initial, boolean secret) {
    TextView l = text(label, 15, MUTED);
    l.setPadding(0, dp(8), 0, dp(3));
    parent.addView(l);
    EditText e = new EditText(this);
    e.setSingleLine(true);
    e.setText(initial);
    e.setTextColor(TEXT);
    e.setTextSize(19);
    e.setPadding(dp(14), dp(7), dp(14), dp(7));
    e.setBackground(bg(Color.rgb(17, 29, 46), Color.rgb(82, 105, 130), 1));
    e.setTextDirection(View.TEXT_DIRECTION_LTR);
    e.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
    e.setOnFocusChangeListener(
        (v, f) ->
            v.setBackground(
                bg(Color.rgb(17, 29, 46), f ? FOCUS : Color.rgb(82, 105, 130), f ? 3 : 1)));
    e.setInputType(
        secret
            ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
            : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    parent.addView(e, new LinearLayout.LayoutParams(-1, dp(45)));
    return e;
  }

  private void showSetup() {
    screen = "setup";
    reset(getString(R.string.login_title), getString(R.string.login_help), false);
    LinearLayout form = new LinearLayout(this);
    form.setOrientation(LinearLayout.VERTICAL);
    form.setPadding(dp(22), dp(6), dp(22), dp(14));
    form.setBackground(bg(PANEL, Color.rgb(48, 66, 87), 1));
    LinearLayout.LayoutParams formParams = new LinearLayout.LayoutParams(dp(570), -2);
    formParams.gravity = Gravity.CENTER_HORIZONTAL;
    body.addView(form, formParams);
    EditText host =
        input(
            form,
            getString(R.string.recorder_address),
            config == null ? "" : config.optString("host"),
            false);
    EditText user =
        input(
            form,
            getString(R.string.username),
            config == null ? "" : config.optString("username"),
            false);
    EditText password =
        input(
            form,
            getString(R.string.password),
            config == null ? "" : config.optString("password"),
            true);
    LinearLayout buttons = row();
    buttons.setPadding(0, dp(15), 0, 0);
    form.addView(buttons);
    TextView connect =
        button(
            getString(R.string.connect),
            () -> {
              String h = host.getText().toString().trim(),
                  u = user.getText().toString().trim(),
                  p = password.getText().toString();
              if (!h.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}") || u.isEmpty() || p.isEmpty()) {
                status.setText(getString(R.string.login_required));
                return;
              }
              status.setText(getString(R.string.checking));
              int token = generation;
              io.execute(
                  () -> {
                    try {
                      JSONObject next =
                          new JSONObject()
                              .put("host", h)
                              .put("httpPort", 80)
                              .put("rtspPort", 554)
                              .put("username", u)
                              .put("password", p)
                              .put("timezone", zone.getId());
                      NvrClient test = new NvrClient(h, 80, 554, u, p, zone);
                      String name = test.model();
                      List<NvrClient.Channel> list = test.channels();
                      if (list.isEmpty()) throw new Exception("No camera channels were returned.");
                      new SettingsStore(this).save(next);
                      handler.post(
                          () -> {
                            if (token != generation || !active) return;
                            config = next;
                            client = test;
                            model = name;
                            channels.clear();
                            channels.addAll(list);
                            selectedChannel = channels.get(0);
                            pageIndex = 0;
                            screen = "live";
                            showLive();
                          });
                    } catch (Exception ex) {
                      handler.post(
                          () -> {
                            if (token == generation) status.setText(friendly(ex));
                          });
                    }
                  });
            });
    buttons.addView(connect);
    if (config != null)
      addButton(
          buttons,
          getString(R.string.cancel),
          () -> {
            screen = "live";
            showLive();
          });
    connect.requestFocus();
  }

  private void loadChannels() {
    loading = true;
    reset(getString(R.string.app_name), getString(R.string.connecting_recorder), true);
    int token = generation;
    io.execute(
        () -> {
          try {
            String name = client.model();
            List<NvrClient.Channel> list = client.channels();
            handler.post(
                () -> {
                  loading = false;
                  if (token != generation || !active) return;
                  model = name;
                  channels.clear();
                  channels.addAll(list);
                  if (!channels.isEmpty()) selectedChannel = channels.get(0);
                  showLive();
                });
          } catch (Exception e) {
            handler.post(
                () -> {
                  loading = false;
                  if (token != generation) return;
                  if (e instanceof NvrClient.AuthException) {
                    showSetup();
                    status.setText(getString(R.string.auth_error));
                    return;
                  }
                  status.setText(friendly(e));
                  addButton(body, getString(R.string.retry), this::loadChannels);
                  addButton(body, getString(R.string.connection), this::showSetup);
                  body.getChildAt(0).requestFocus();
                });
          }
        });
  }

  private List<NvrClient.Channel> visibleChannels() {
    return CameraOrder.visible(channels, cameraRanks);
  }

  private void showLive() {
    screen = "live";
    List<NvrClient.Channel> list = visibleChannels();
    int pages = Math.max(1, (list.size() + 8) / 9);
    pageIndex = Math.min(pageIndex, pages - 1);
    reset(getString(R.string.app_name), getString(R.string.live_summary, list.size()), true);
    if (list.isEmpty()) {
      body.addView(text(getString(R.string.no_online), 24, TEXT));
      addButton(body, getString(R.string.refresh), this::loadChannels);
      return;
    }
    int first = pageIndex * 9;
    LinearLayout grid = new LinearLayout(this);
    grid.setOrientation(LinearLayout.VERTICAL);
    body.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
    View firstCard = null, selectedCard = null;
    for (int r = 0; r < 3; r++) {
      LinearLayout line = row();
      line.setGravity(Gravity.TOP);
      // Grid rows run left to right within the Arabic interface.
      line.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
      grid.addView(line, new LinearLayout.LayoutParams(-1, 0, 1));
      for (int col = 0; col < 3; col++) {
        int index = first + r * 3 + col;
        if (index >= list.size()) {
          line.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1));
          continue;
        }
        NvrClient.Channel c = list.get(index);
        FrameLayout card = new FrameLayout(this);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.setPadding(dp(5), dp(5), dp(5), dp(5));
        card.setFocusable(true);
        card.setClickable(true);
        card.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        card.setContentDescription(getString(R.string.camera_description, cameraLabel(c)));
        selectStyle(card, false);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -1, 1);
        cp.setMargins(dp(5), dp(5), dp(5), dp(5));
        line.addView(card, cp);
        VLCVideoLayout video = new VLCVideoLayout(this);
        card.addView(video, new FrameLayout.LayoutParams(-1, -1));
        TextView label = text(cameraLabel(c), 14, TEXT);
        label.setTypeface(null, Typeface.BOLD);
        label.setPadding(dp(9), dp(3), dp(9), dp(3));
        label.setBackgroundColor(0xDC122238);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        card.addView(label, lp);
        TextView state = text(getString(R.string.connecting), 15, MUTED);
        state.setGravity(Gravity.CENTER);
        card.addView(state, new FrameLayout.LayoutParams(-1, -1));
        card.setOnFocusChangeListener(
            (v, f) -> {
              selectStyle(v, f);
              v.animate().scaleX(f ? 1.015f : 1f).scaleY(f ? 1.015f : 1f).setDuration(100).start();
            });
        card.setOnClickListener(
            v -> {
              if (selectedChannel == null || selectedChannel.number != c.number) {
                clips.clear();
                more = false;
              }
              selectedChannel = c;
              returnScreen = "live";
              showPlayer(c, null);
            });
        try {
          startVideo(video, client.liveUri(c, true), state, true);
        } catch (Exception e) {
          state.setText(getString(R.string.unavailable));
        }
        if (firstCard == null) firstCard = card;
        if (selectedChannel != null && selectedChannel.number == c.number) selectedCard = card;
      }
    }
    LinearLayout foot = row();
    foot.setPadding(dp(5), dp(9), dp(5), 0);
    TextView hint = text(getString(R.string.remote_hint), 14, MUTED);
    foot.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
    if (pages > 1) {
      if (pageIndex > 0)
        addButton(
            foot,
            getString(R.string.previous),
            () -> {
              pageIndex--;
              showLive();
            });
      foot.addView(text((pageIndex + 1) + " / " + pages + "  ", 16, TEXT));
      if (pageIndex + 1 < pages)
        addButton(
            foot,
            getString(R.string.next),
            () -> {
              pageIndex++;
              showLive();
            });
    }
    body.addView(foot);
    if (selectedCard != null) selectedCard.requestFocus();
    else if (firstCard != null) firstCard.requestFocus();
  }

  private void startVideo(VLCVideoLayout layout, String uri, TextView state, boolean mute) {
    int token = generation;
    layout.post(
        () -> {
          if (token != generation || paused || !active) return;
          MediaPlayer player = new MediaPlayer(vlc);
          players.add(player);
          player.attachViews(layout, null, false, false);
          player.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT);
          player.setEventListener(
              e -> {
                if (token != generation || !active) return;
                if (e.type == MediaPlayer.Event.Playing) {
                  player.setVolume(mute ? 0 : 75);
                  if (screen.equals("player") && startedAt < 0)
                    startedAt = SystemClock.elapsedRealtime();
                } else if (e.type == MediaPlayer.Event.Paused) {
                  if (startedAt >= 0) playedMs += SystemClock.elapsedRealtime() - startedAt;
                  startedAt = -1;
                } else if (e.type == MediaPlayer.Event.EncounteredError) {
                  state.setText(getString(R.string.stream_error));
                  state.setVisibility(View.VISIBLE);
                } else if (e.type == MediaPlayer.Event.EndReached) {
                  state.setText(getString(R.string.stream_ended));
                  state.setVisibility(View.VISIBLE);
                }
              });
          Media media = new Media(vlc, Uri.parse(uri));
          // Nine independent MediaCodec instances exhaust this Streamer's decoder resources.
          // Decode the small previews in software; reserve hardware for one main stream.
          media.setHWDecoderEnabled(!mute, false);
          if (mute) {
            media.addOption(":codec=avcodec");
            media.addOption(":avcodec-threads=1");
          } else {
            // The NVR's 4K keyframes can exceed live555's default 500 KB receive buffer.
            media.addOption(":rtsp-frame-buffer-size=4000000");
          }
          media.addOption(":rtsp-tcp");
          media.addOption(":network-caching=600");
          if (mute) media.addOption(":no-audio");
          player.setMedia(media);
          media.release();
          videoHealth.put(player, (mute ? "grid" : "main") + " starting");
          video.execute(
              () -> {
                if (token != generation || paused || !active) return;
                player.play();
                // Both startup/statistics and potentially blocking stop operations run away from
                // UI.
                video.schedule(
                    new Runnable() {
                      @Override
                      public void run() {
                        if (token != generation || !active || player.isReleased()) return;
                        org.videolan.libvlc.interfaces.IMedia current = player.getMedia();
                        if (current == null) return;
                        org.videolan.libvlc.interfaces.IMedia.Stats stats;
                        try {
                          stats = current.getStats();
                        } finally {
                          current.release();
                        }
                        if (token != generation || !active) return;
                        if (stats != null) {
                          videoHealth.put(
                              player,
                              (mute ? "grid software" : "main hardware")
                                  + " decoded="
                                  + stats.decodedVideo
                                  + " displayed="
                                  + stats.displayedPictures);
                          if (stats.displayedPictures > 0)
                            handler.post(
                                () -> {
                                  if (token == generation && active) state.setVisibility(View.GONE);
                                });
                        }
                        int playerState = player.getPlayerState();
                        if (playerState != Media.State.Ended && playerState != Media.State.Error)
                          video.schedule(this, 1, TimeUnit.SECONDS);
                      }
                    },
                    500,
                    TimeUnit.MILLISECONDS);
              });
        });
  }

  private void releasePlayers() {
    for (MediaPlayer p : new ArrayList<>(players)) {
      p.setEventListener(null);
      // Surface callbacks belong to the UI thread. Detach before removing the old screen.
      p.detachViews();
      videoHealth.remove(p);
      // RTSP stop can wait on decoder/network threads; it must never block remote navigation.
      // The same queue serializes new play calls behind teardown of the previous screen.
      video.execute(
          () -> {
            try {
              p.stop();
            } finally {
              p.release();
            }
          });
    }
    players.clear();
  }

  @Override
  public void dump(String prefix, FileDescriptor fd, PrintWriter writer, String[] args) {
    super.dump(prefix, fd, writer, args);
    writer.println(prefix + "CameraPlayback screen=" + screen + " players=" + players.size());
    for (Map.Entry<MediaPlayer, String> entry : videoHealth.entrySet())
      writer.println(
          prefix
              + "CameraPlayer "
              + Integer.toHexString(System.identityHashCode(entry.getKey()))
              + " "
              + entry.getValue());
  }

  private void showPlayer(NvrClient.Channel camera, NvrClient.Clip clip) {
    showPlayer(camera, clip, null);
  }

  private void showPlayer(NvrClient.Channel camera, NvrClient.Clip clip, Instant requestedStart) {
    reset(
        cameraLabel(camera),
        clip == null
            ? getString(R.string.live_back)
            : day.format(clip.start.atZone(zone).toLocalDate())
                + "  ·  "
                + time.format(clip.start)
                + " – "
                + time.format(clip.end),
        false);
    screen = "player";
    playingCamera = camera;
    playingClip = clip;
    playbackStart =
        requestedStart != null
                && clip != null
                && requestedStart.isAfter(clip.start)
                && requestedStart.isBefore(clip.end)
            ? requestedStart
            : clip == null ? null : clip.start;
    playedMs = 0;
    startedAt = -1;
    FrameLayout stage = new FrameLayout(this);
    stage.setBackgroundColor(Color.BLACK);
    body.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
    if (clip == null) {
      liveVideoFocus = stage;
      stage.setFocusable(true);
      stage.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
      stage.setContentDescription(getString(R.string.live_switch_hint));
      stage.setOnFocusChangeListener(
          (view, focused) -> {
            stage.setForeground(
                bg(Color.TRANSPARENT, focused ? FOCUS : Color.TRANSPARENT, focused ? 2 : 0));
            status.setText(
                getString(focused ? R.string.live_switch_hint : R.string.live_controls_hint));
          });
    }
    VLCVideoLayout video = new VLCVideoLayout(this);
    stage.addView(video, new FrameLayout.LayoutParams(-1, -1));
    TextView state = text(getString(R.string.connecting), 22, TEXT);
    state.setGravity(Gravity.CENTER);
    stage.addView(state, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout controls = row();
    controls.setGravity(Gravity.CENTER);
    controls.setPadding(0, dp(12), 0, 0);
    addButton(
        controls,
        getString(R.string.back),
        () -> {
          if (returnScreen.equals("recordings")) showRecordings();
          else showLive();
        });
    if (clip != null) addButton(controls, getString(R.string.rewind), () -> seek(-30000));
    TextView pause =
        button(
            getString(R.string.pause_play),
            () -> {
              if (!players.isEmpty()) {
                MediaPlayer p = players.get(0);
                if (p.isPlaying()) p.pause();
                else p.play();
              }
            });
    controls.addView(pause);
    if (clip != null) addButton(controls, getString(R.string.forward), () -> seek(30000));
    else
      addButton(
          controls,
          getString(R.string.recordings),
          () -> {
            screen = "recordings";
            showRecordings();
          });
    body.addView(controls);
    if (clip == null) stage.requestFocus();
    else pause.requestFocus();
    try {
      startVideo(
          video,
          clip == null ? client.liveUri(camera, false) : client.playbackUri(clip, requestedStart),
          state,
          false);
    } catch (Exception e) {
      state.setText(getString(R.string.invalid_video));
    }
  }

  private void switchLiveCamera(int direction) {
    List<NvrClient.Channel> list = visibleChannels();
    if (playingCamera == null) return;
    NvrClient.Channel next = CameraOrder.adjacent(list, playingCamera.number, direction);
    if (next == null || next.number == playingCamera.number) return;
    selectedChannel = next;
    clips.clear();
    more = false;
    pageIndex = list.indexOf(next) / 9;
    returnScreen = "live";
    showPlayer(next, null);
  }

  private void seek(long delta) {
    if (!players.isEmpty()) {
      MediaPlayer p = players.get(0);
      if (p.isSeekable())
        p.setTime(
            Math.max(
                0,
                Math.min(p.getTime() + delta, p.getLength() > 0 ? p.getLength() : Long.MAX_VALUE)));
      else if (playingClip != null && playbackStart != null) {
        // This NVR does not advertise RTSP seeking. Reopen the requested time instead.
        long elapsed = playedMs + (startedAt < 0 ? 0 : SystemClock.elapsedRealtime() - startedAt);
        Instant target = playbackStart.plusMillis(elapsed + delta);
        if (target.isBefore(playingClip.start)) target = playingClip.start;
        if (!target.isBefore(playingClip.end)) target = playingClip.end.minusMillis(1000);
        showPlayer(playingCamera, playingClip, target);
      }
    }
  }

  private void showRecordings() {
    screen = "recordings";
    reset(getString(R.string.recordings), getString(R.string.recordings_help), true);
    List<NvrClient.Channel> available = visibleChannels();
    if (available.isEmpty()) available = channels;
    if (available.isEmpty()) {
      body.addView(text(getString(R.string.connect_first), 24, TEXT));
      return;
    }
    if (selectedChannel == null) selectedChannel = available.get(0);
    LinearLayout filters = row();
    addButton(filters, cameraLabel(selectedChannel) + " ▾", this::chooseCamera);
    addButton(filters, day.format(recordingDay) + " ▾", this::chooseDate);
    addButton(filters, getString(R.string.find_recordings), () -> searchRecordings(false, null));
    body.addView(filters);
    LinearLayout shortcuts = row();
    shortcuts.setPadding(0, dp(10), 0, dp(10));
    addButton(
        shortcuts,
        getString(R.string.today),
        () -> {
          recordingDay = LocalDate.now(zone);
          showRecordings();
          searchRecordings(false, null);
        });
    addButton(
        shortcuts,
        getString(R.string.yesterday),
        () -> {
          recordingDay = LocalDate.now(zone).minusDays(1);
          showRecordings();
          searchRecordings(false, null);
        });
    addButton(
        shortcuts,
        getString(R.string.five_minutes),
        () -> {
          recordingDay = LocalDate.now(zone);
          showRecordings();
          searchRecordings(false, Instant.now().minusSeconds(300));
        });
    body.addView(shortcuts);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    LinearLayout list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    scroll.addView(list);
    body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    list.setTag("clips");
    renderClips(list);
    filters.getChildAt(2).requestFocus();
  }

  private void chooseCamera() {
    List<NvrClient.Channel> list = visibleChannels();
    if (list.isEmpty()) list = channels;
    final List<NvrClient.Channel> options = list;
    String[] labels = new String[list.size()];
    for (int i = 0; i < labels.length; i++) labels[i] = cameraLabel(list.get(i));
    new AlertDialog.Builder(this)
        .setTitle(getString(R.string.choose_camera))
        .setItems(
            labels,
            (d, w) -> {
              selectedChannel = options.get(w);
              clips.clear();
              more = false;
              showRecordings();
            })
        .setNegativeButton(getString(R.string.cancel), null)
        .show();
  }

  private void chooseDate() {
    DatePickerDialog dialog =
        new DatePickerDialog(
            this,
            (v, y, m, d) -> {
              recordingDay = LocalDate.of(y, m + 1, d);
              clips.clear();
              more = false;
              showRecordings();
            },
            recordingDay.getYear(),
            recordingDay.getMonthValue() - 1,
            recordingDay.getDayOfMonth());
    dialog.getDatePicker().setMaxDate(System.currentTimeMillis());
    dialog.show();
  }

  private String recordingTime(Instant instant) {
    LocalDate date = instant.atZone(zone).toLocalDate();
    return (date.equals(recordingDay) ? "" : day.format(date) + "  ") + time.format(instant);
  }

  private void renderClips(LinearLayout list) {
    list.removeAllViews();
    if (clips.isEmpty()) {
      TextView msg = text(getString(R.string.recordings_empty_hint), 21, MUTED);
      msg.setPadding(dp(10), dp(25), 0, 0);
      list.addView(msg);
      return;
    }
    for (NvrClient.Clip clip : clips) {
      String label = recordingTime(clip.start) + "  –  " + recordingTime(clip.end);
      TextView b =
          button(
              "▶   " + label,
              () -> {
                returnScreen = "recordings";
                showPlayer(selectedChannel, clip);
              });
      b.setGravity(Gravity.CENTER_VERTICAL);
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(58));
      p.bottomMargin = dp(9);
      list.addView(b, p);
    }
    if (more) addButton(list, getString(R.string.load_more), () -> searchRecordings(true, null));
  }

  private void searchRecordings(boolean append, Instant quickStart) {
    LinearLayout list = body.findViewWithTag("clips");
    if (list == null || selectedChannel == null) return;
    if (!append) {
      clips.clear();
      offset = 0;
      searchId = UUID.randomUUID().toString();
      more = false;
      list.removeAllViews();
      list.addView(text(getString(R.string.searching), 22, MUTED));
    } else status.setText(getString(R.string.loading_more));
    int token = generation, channel = selectedChannel.number;
    Instant start = quickStart == null ? recordingDay.atStartOfDay(zone).toInstant() : quickStart;
    Instant end = recordingDay.plusDays(1).atStartOfDay(zone).toInstant();
    if (end.isAfter(Instant.now())) end = Instant.now();
    final Instant until = end;
    final int position = offset;
    final String id = searchId;
    io.execute(
        () -> {
          try {
            NvrClient.SearchPage result = client.search(channel, start, until, id, position);
            handler.post(
                () -> {
                  if (token != generation || !active) return;
                  clips.addAll(result.clips);
                  offset += result.clips.size();
                  more = result.more && !result.clips.isEmpty();
                  status.setText(
                      getString(R.string.recordings_summary, cameraLabel(selectedChannel)));
                  renderClips(list);
                  if (clips.isEmpty()) {
                    list.removeAllViews();
                    list.addView(text(getString(R.string.no_recordings), 21, MUTED));
                  } else if (quickStart != null) {
                    returnScreen = "recordings";
                    showPlayer(selectedChannel, clips.get(0), quickStart);
                  } else list.getChildAt(0).requestFocus();
                });
          } catch (Exception e) {
            handler.post(
                () -> {
                  if (token != generation) return;
                  status.setText(friendly(e));
                  list.removeAllViews();
                  list.addView(text(getString(R.string.recordings_error), 21, MUTED));
                  addButton(list, getString(R.string.retry), () -> searchRecordings(false, null));
                });
          }
        });
  }

  private String friendly(Exception e) {
    if (e instanceof NvrClient.AuthException) return getString(R.string.auth_error);
    if (e instanceof java.net.SocketTimeoutException) return getString(R.string.timeout);
    return getString(R.string.connection_error);
  }

  @Override
  public void onBackPressed() {
    if (screen.equals("player")) {
      if (returnScreen.equals("recordings")) showRecordings();
      else showLive();
    } else if (screen.equals("recordings") || screen.equals("setup") && config != null) showLive();
    else super.onBackPressed();
  }

  @Override
  public boolean onKeyDown(int key, android.view.KeyEvent event) {
    if (screen.equals("player") && playingClip == null && liveVideoFocus != null) {
      if (liveVideoFocus.hasFocus()) {
        if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
          if (event.getRepeatCount() == 0)
            switchLiveCamera(key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
          return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
          // Down moves to the controls; OK on the video must not activate a button.
          return true;
        }
      } else if (key == KeyEvent.KEYCODE_DPAD_UP) {
        liveVideoFocus.requestFocus();
        return true;
      }
    }
    if (screen.equals("player") && key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && !players.isEmpty()) {
      MediaPlayer p = players.get(0);
      if (p.isPlaying()) p.pause();
      else p.play();
      return true;
    }
    return super.onKeyDown(key, event);
  }

  @Override
  protected void onPause() {
    super.onPause();
    paused = true;
    generation++;
    releasePlayers();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (paused) {
      paused = false;
      if (config != null) {
        if (screen.equals("setup")) return;
        if (channels.isEmpty()) loadChannels();
        else if (screen.equals("recordings")
            || screen.equals("player") && returnScreen.equals("recordings")) showRecordings();
        else showLive();
      } else showSetup();
    }
  }

  @Override
  protected void onDestroy() {
    active = false;
    generation++;
    handler.removeCallbacksAndMessages(null);
    releasePlayers();
    io.shutdownNow();
    if (vlc != null) video.execute(() -> vlc.release());
    video.shutdown();
    super.onDestroy();
  }
}
