#!/usr/bin/env python3
"""Exercise the real PlayerEngine with deterministic codec boundary stubs."""

import os
from pathlib import Path
import subprocess
import sys
import tempfile


ROOT = Path(os.environ.get("PLAYER_SOURCE_ROOT", Path(__file__).resolve().parents[2]))
SOURCES = {
    "android/util/Log.java": """
package android.util;
public class Log {
    public static int i(String tag, String msg) { return 0; }
    public static int w(String tag, String msg) { return 0; }
    public static int e(String tag, String msg, Throwable t) { return 0; }
}
""",
    "android/media/MediaFormat.java": """
package android.media;
public class MediaFormat {
    public static final String KEY_MIME="mime", KEY_SAMPLE_RATE="sample-rate",
        KEY_CHANNEL_COUNT="channel-count", KEY_PCM_ENCODING="pcm-encoding";
    public String getString(String key) { return "video/hevc"; }
    public int getInteger(String key) { return 0; }
    public boolean containsKey(String key) { return false; }
}
""",
    "android/media/MediaExtractor.java": """
package android.media;
import java.io.IOException;
import java.nio.ByteBuffer;
public class MediaExtractor {
    private int sample;
    public void setDataSource(String path) throws IOException {
        if (path.equals("missing")) throw new IOException("missing fixture");
    }
    public int getTrackCount() { return 1; }
    public MediaFormat getTrackFormat(int track) { return new MediaFormat(); }
    public void selectTrack(int track) { }
    public int readSampleData(ByteBuffer b, int offset) { return sample++ == 0 ? 1 : -1; }
    public long getSampleTime() { return 0; }
    public boolean advance() { return true; }
    public void release() { }
}
""",
    "android/media/MediaCodec.java": """
package android.media;
import java.nio.ByteBuffer;
import android.view.Surface;
public class MediaCodec {
    public static final int BUFFER_FLAG_END_OF_STREAM=4,
        INFO_OUTPUT_FORMAT_CHANGED=-2, INFO_OUTPUT_BUFFERS_CHANGED=-3;
    public static boolean failDecode;
    private boolean eos;
    public static class BufferInfo {
        public int size, offset, flags;
        public long presentationTimeUs;
    }
    public static MediaCodec createDecoderByType(String mime) { return new MediaCodec(); }
    public void configure(MediaFormat f, Surface s, Object crypto, int flags) { }
    public void start() { }
    public String getName() { return "fixture"; }
    public int dequeueInputBuffer(long timeout) { return 0; }
    public ByteBuffer getInputBuffer(int index) { return ByteBuffer.allocate(8); }
    public ByteBuffer getOutputBuffer(int index) { return ByteBuffer.allocate(8); }
    public void queueInputBuffer(int index, int offset, int size, long pts, int flags) {
        eos = flags == BUFFER_FLAG_END_OF_STREAM;
    }
    public int dequeueOutputBuffer(BufferInfo info, long timeout) {
        if (failDecode) throw new IllegalStateException("decode fixture");
        info.size = eos ? 0 : 1;
        info.flags = eos ? BUFFER_FLAG_END_OF_STREAM : 0;
        return 0;
    }
    public void releaseOutputBuffer(int index, boolean render) { }
    public MediaFormat getOutputFormat() { return new MediaFormat(); }
    public void stop() { }
    public void release() { }
}
""",
    "PlayerRegression.java": """
import android.media.MediaCodec;
import android.media.MediaFormat;
import io.github.fkoscreen.player.PlayerEngine;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class PlayerRegression {
    static class Observer implements PlayerEngine.Listener {
        final List<String> states = new CopyOnWriteArrayList<>();
        volatile CountDownLatch terminal = new CountDownLatch(1);
        volatile boolean runningAtTerminal;
        PlayerEngine engine;
        public void onState(String state) {
            states.add(state);
            if (state.equals("ENDED") || state.equals("ERROR")) {
                runningAtTerminal = engine.isRunning();
                terminal.countDown();
            }
        }
        public void onVideoCodec(String name) { }
        public void onVideoInputFormat(MediaFormat format) { }
        public void onVideoOutputFormat(MediaFormat format) { }
        public void onAudioInputFormat(MediaFormat format) { }
        public void onProgress(long frames, long pts) { }
        public void onError(String msg) { }
    }
    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
    static void await(Observer o, String expected) throws Exception {
        check(o.terminal.await(5, TimeUnit.SECONDS), "terminal event not delivered: " + o.states);
        check(!o.runningAtTerminal, "terminal callback still reports running=true");
        check(!o.engine.isRunning(), "engine remains running after " + expected);
        check(o.engine.getState().equals(expected), "terminal state overwritten: " + o.states);
        Field f = PlayerEngine.class.getDeclaredField("vThread");
        f.setAccessible(true);
        Thread worker = (Thread) f.get(o.engine);
        if (worker != null) {
            worker.join(1000);
            check(!worker.isAlive(), "video worker did not exit");
        }
    }
    public static void main(String[] args) throws Exception {
        Observer o = new Observer();
        o.engine = new PlayerEngine(o);
        try {
            switch (args[0]) {
                case "eos":
                    o.engine.start(null, "video");
                    await(o, "ENDED");
                    check(o.engine.getFrameCount() == 1, "fixture did not render a frame");
                    break;
                case "decode_error":
                    MediaCodec.failDecode = true;
                    o.engine.start(null, "video");
                    await(o, "ERROR");
                    break;
                case "missing_file":
                    o.engine.start(null, "missing");
                    await(o, "ERROR");
                    check(!o.states.contains("PLAYING"), "failed source announced PLAYING");
                    break;
                case "restart":
                    o.engine.start(null, "video");
                    await(o, "ENDED");
                    o.terminal = new CountDownLatch(1);
                    o.engine.start(null, "video");
                    await(o, "ENDED");
                    break;
                default: throw new AssertionError("unknown case " + args[0]);
            }
            System.out.println("PASS player/" + args[0]);
        } finally {
            o.engine.stop();
        }
    }
}
""",
}


def android_jar():
    explicit = os.environ.get("ANDROID_JAR")
    if explicit:
        return Path(explicit)
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or
               Path.home() / "Android/Sdk")
    jars = list(sdk.glob("platforms/*/android.jar"))
    if not jars:
        raise SystemExit("Set ANDROID_JAR or ANDROID_HOME to an installed Android SDK.")
    return max(jars, key=lambda p: tuple(int(x) for x in p.parent.name.removeprefix("android-").split(".")
                                       if x.isdigit()))


def activity_fixture():
    source = (ROOT / "module/player/src/main/java/io/github/fkoscreen/player/MainActivity.java").read_text()

    def method(signature):
        start = source.index(signature)
        opening = source.index("{", start)
        depth = 1
        end = opening + 1
        while depth:
            depth += (source[end] == "{") - (source[end] == "}")
            end += 1
        return source[start:end]

    methods = "\n".join(method(signature) for signature in [
        "private void playFile(String path)",
        "private void startEngine(Surface s, String path)",
        "private void doStop()",
        "public void onState(String state)",
    ])
    return """
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.session.PlaybackState;
import android.view.Surface;
import android.view.View;
import io.github.fkoscreen.player.PlayerEngine;
import java.util.concurrent.ConcurrentLinkedQueue;

public class ActivityRegression implements PlayerEngine.Listener {
    static class UiQueue {
        final ConcurrentLinkedQueue<Runnable> tasks = new ConcurrentLinkedQueue<>();
        void post(Runnable task) { tasks.add(task); }
        void drain() {
            for (Runnable task; (task = tasks.poll()) != null;) task.run();
        }
    }
    static class ProbeSurface {
        int visibility = View.VISIBLE;
        void setVisibility(int value) { visibility = value; }
        int getVisibility() { return visibility; }
    }
    final UiQueue ui = new UiQueue();
    final ProbeSurface surfaceView = new ProbeSurface();
    PlayerEngine engine = new PlayerEngine(this);
    Surface surface;
    volatile long playbackRequestId;
    volatile long engineRequestId;
    String pendingPath = "queued video";
    String engineState = "IDLE";
    String currentFile, videoInDesc, videoInRaw, codecName, videoOutDesc, audioInDesc, lastError;
    long frames, ptsUs;
    int sessionState = PlaybackState.STATE_NONE;
    int windowColorMode = 2;
    void updateSessionState(int value) { sessionState = value; }
    void setWindowColorMode(int value) { windowColorMode = value; }
    void refreshStatus() { }
    public void onVideoCodec(String name) { }
    public void onVideoInputFormat(MediaFormat format) { }
    public void onVideoOutputFormat(MediaFormat format) { }
    public void onAudioInputFormat(MediaFormat format) { }
    public void onProgress(long frames, long pts) { }
    public void onError(String msg) { }
""" + methods + """
    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
    void checkStopped() {
        check(!engine.isRunning(), "engine still running");
        check(sessionState == PlaybackState.STATE_STOPPED, "MediaSession still PLAYING");
        check(windowColorMode == 0, "window still advertises HDR");
        check(surfaceView.visibility == View.INVISIBLE, "HDR Surface still visible");
        check(pendingPath == null, "cancelled playback remains queued");
    }
    public static void main(String[] args) throws Exception {
        ActivityRegression activity = new ActivityRegression();
        try {
            if (args[0].equals("ui_eos")) {
                activity.startEngine(null, "video");
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!activity.engine.getState().equals("ENDED") && System.nanoTime() < deadline)
                    Thread.sleep(1);
                check(activity.engine.getState().equals("ENDED"), "video did not end");
                // isRunning() synchronizes with start() and the listener before draining UI work.
                activity.engine.isRunning();
                var field = PlayerEngine.class.getDeclaredField("vThread");
                field.setAccessible(true);
                ((Thread) field.get(activity.engine)).join(1000);
                activity.ui.drain();
                activity.checkStopped();
            } else if (args[0].equals("ui_failed_start")) {
                activity.startEngine(null, "missing");
                check(activity.sessionState != PlaybackState.STATE_PLAYING,
                        "failed source announced a playing media session");
                activity.ui.drain();
                activity.checkStopped();
            } else if (args[0].equals("ui_stop")) {
                activity.sessionState = PlaybackState.STATE_PLAYING;
                activity.doStop();
                activity.ui.drain();
                activity.checkStopped();
            } else if (args[0].equals("ui_eos_new_request") ||
                       args[0].equals("ui_error_new_request")) {
                boolean error = args[0].equals("ui_error_new_request");
                MediaCodec.failDecode = error;
                activity.startEngine(null, "video");
                String terminal = error ? "ERROR" : "ENDED";
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!activity.engine.getState().equals(terminal) && System.nanoTime() < deadline)
                    Thread.sleep(1);
                check(activity.engine.getState().equals(terminal), "video did not terminate");
                activity.engine.isRunning();
                var field = PlayerEngine.class.getDeclaredField("vThread");
                field.setAccessible(true);
                ((Thread) field.get(activity.engine)).join(1000);
                activity.surface = null;
                activity.playFile("newer playback");
                check("newer playback".equals(activity.pendingPath), "new request was not queued");
                activity.ui.drain();
                check("newer playback".equals(activity.pendingPath),
                        "old " + terminal + " callback cancelled newer WAIT_SURFACE playback");
                check(activity.engineState.equals("WAIT_SURFACE"), "old callback replaced new state");
                check(activity.surfaceView.visibility == View.VISIBLE, "new surface was hidden");
                check(activity.windowColorMode == 2, "new HDR request was reset to SDR");
            } else throw new AssertionError("unknown case " + args[0]);
            System.out.println("PASS player/" + args[0]);
        } finally {
            activity.engine.stop();
        }
    }
}
"""


def main():
    cases = sys.argv[1:] or ["eos", "decode_error", "missing_file", "restart",
                            "ui_eos", "ui_failed_start", "ui_stop",
                            "ui_eos_new_request", "ui_error_new_request"]
    jar = android_jar()
    with tempfile.TemporaryDirectory(prefix="fkhdr-player-test-") as work:
        work = Path(work)
        sources = []
        for name, content in {**SOURCES, "ActivityRegression.java": activity_fixture()}.items():
            path = work / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content)
            sources.append(str(path))
        classes = work / "classes"
        subprocess.run(["javac", "--release", "17", "-cp", str(jar), "-d", str(classes), *sources,
                        str(ROOT / "module/player/src/main/java/io/github/fkoscreen/player/PlayerEngine.java")],
                       check=True)
        failures = 0
        for case in cases:
            result = subprocess.run(["java", "-cp", os.pathsep.join([str(classes), str(jar)]),
                                     "ActivityRegression" if case.startswith("ui_") else "PlayerRegression",
                                     case], timeout=20)
            failures += result.returncode != 0
        return int(failures != 0)


if __name__ == "__main__":
    raise SystemExit(main())
