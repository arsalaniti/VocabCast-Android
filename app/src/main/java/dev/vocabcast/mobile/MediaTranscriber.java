package dev.vocabcast.mobile;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;

final class MediaTranscriber {
    static final long MODEL_BYTES = 32166155;
    private static final String HASH = "c77c5766f1cef09b6b7d47f21b546cbddd4157886b3b5d6d4f709e91e66c7c2b";
    private static final String MODEL_URL =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.en-q5_1.bin";
    private static final int SAMPLE_RATE = 16000;
    private static native long open(String path);
    private static native String decode(long context, float[] samples, int size, int threads);
    private static native void close(long context);

    static File model(Context context) {
        return new File(context.getFilesDir(), "whisper-tiny-en-q5.bin");
    }

    static void check(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) throw new CancellationException();
    }

    static void download(Context context, BooleanSupplier cancelled, Consumer<String> progress) throws Exception {
        File target = model(context);
        if (target.length() == MODEL_BYTES) return;
        if (context.getFilesDir().getUsableSpace() < MODEL_BYTES + 8 * 1024 * 1024)
            throw new IOException("برای مدل گفتار فضای خالی کافی نیست.");
        File partial = new File(target.getPath() + ".part");
        HttpsURLConnection connection = (HttpsURLConnection) new URL(MODEL_URL).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(15000);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(partial)) {
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int last = -1;
            for (int n; (n = in.read(buffer)) != -1;) {
                check(cancelled);
                total += n;
                if (total > MODEL_BYTES) throw new IOException("اندازهٔ مدل گفتار مطابق انتظار نیست.");
                digest.update(buffer, 0, n);
                out.write(buffer, 0, n);
                int percent = (int)(total * 100 / MODEL_BYTES);
                if (percent != last) progress.accept("دانلود مدل گفتار · " + percent + "٪");
                last = percent;
            }
            if (total != MODEL_BYTES || !HASH.equals(hex(digest.digest())))
                throw new IOException("صحت فایل مدل گفتار تأیید نشد. دوباره تلاش کن.");
            out.getFD().sync();
            check(cancelled);
        } catch (Exception e) {
            partial.delete();
            throw e;
        } finally {
            connection.disconnect();
        }
        if (!partial.renameTo(target)) {
            partial.delete();
            throw new IOException("ذخیرهٔ مدل روی گوشی ناموفق بود.");
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder();
        for (byte b : bytes) value.append(String.format(Locale.ROOT, "%02x", b & 255));
        return value.toString();
    }

    static List<Lexicon.Line> transcribe(Context context, Uri uri, BooleanSupplier cancelled,
                                        Consumer<String> progress) throws Exception {
        System.loadLibrary("vocabcast_whisper");
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        boolean started = false;
        long handle = 0;
        try {
            extractor.setDataSource(context, uri, null);
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat track = extractor.getTrackFormat(i);
                String mime = track.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    format = track;
                    extractor.selectTrack(i);
                    break;
                }
            }
            if (format == null) throw new IOException("در این فایل صدای قابل‌خواندن پیدا نشد.");
            handle = open(model(context).getAbsolutePath());
            if (handle == 0) throw new IOException("مدل گفتار باز نشد. آن را از تنظیمات دوباره بگیر.");
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
            codec.configure(format, null, null, 0);
            codec.start();
            started = true;
            int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int encoding = AudioFormat.ENCODING_PCM_16BIT;
            Chunk chunk = new Chunk(handle, cancelled, progress);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputEnd = false, outputEnd = false;
            long lastActivity = android.os.SystemClock.elapsedRealtime();
            while (!outputEnd) {
                check(cancelled);
                if (!inputEnd) {
                    int index = codec.dequeueInputBuffer(10000);
                    if (index >= 0) {
                        ByteBuffer buffer = codec.getInputBuffer(index);
                        int count = extractor.readSampleData(buffer, 0);
                        if (count < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputEnd = true;
                        } else {
                            codec.queueInputBuffer(index, 0, count, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int index = codec.dequeueOutputBuffer(info, 10000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat output = codec.getOutputFormat();
                    rate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (output.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        encoding = output.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    }
                    if (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT)
                        throw new IOException("قالب صدای این فایل در گوشی پشتیبانی نمی‌شود.");
                } else if (index >= 0) {
                    ByteBuffer pcm = codec.getOutputBuffer(index);
                    if (pcm != null && info.size > 0) {
                        pcm.position(info.offset);
                        pcm.limit(info.offset + info.size);
                        chunk.add(pcm.order(ByteOrder.LITTLE_ENDIAN), rate, channels, encoding, info.presentationTimeUs);
                    }
                    outputEnd = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    codec.releaseOutputBuffer(index, false);
                    lastActivity = android.os.SystemClock.elapsedRealtime();
                } else if (android.os.SystemClock.elapsedRealtime() - lastActivity > 30000) {
                    throw new IOException("خواندن صدا متوقف شد. یک فایل یا قالب دیگر امتحان کن.");
                }
            }
            chunk.flush();
            if (chunk.lines.isEmpty()) throw new IOException("گفتار انگلیسی قابل استفاده پیدا نشد.");
            return chunk.lines;
        } finally {
            if (handle != 0) close(handle);
            if (codec != null) {
                try { if (started) codec.stop(); } finally { codec.release(); }
            }
            extractor.release();
        }
    }

    private static final class Chunk {
        final float[] audio = new float[SAMPLE_RATE * 25];
        final List<Lexicon.Line> lines = new ArrayList<>();
        final long handle;
        final BooleanSupplier cancelled;
        final Consumer<String> progress;
        int size, phase, characters;
        long startMillis;
        double energy;
        Chunk(long handle, BooleanSupplier cancelled, Consumer<String> progress) {
            this.handle = handle; this.cancelled = cancelled; this.progress = progress;
        }
        void add(ByteBuffer bytes, int rate, int channels, int encoding, long timeUs) throws IOException {
            if (rate <= 0 || channels <= 0 || channels > 32) throw new IOException("مشخصات صدا معتبر نیست.");
            boolean floating = encoding == AudioFormat.ENCODING_PCM_FLOAT;
            int frameBytes = channels * (floating ? 4 : 2);
            int frame = 0;
            while (bytes.remaining() >= frameBytes) {
                float sum = 0;
                for (int i = 0; i < channels; i++) sum += floating ? bytes.getFloat() : bytes.getShort() / 32768f;
                float sample = sum / channels;
                phase += SAMPLE_RATE;
                while (phase >= rate) {
                    phase -= rate;
                    if (size == 0) startMillis = Math.max(0, timeUs / 1000 + frame * 1000L / rate);
                    audio[size++] = sample;
                    energy += sample * sample;
                    if (size == audio.length) flush();
                }
                frame++;
            }
        }
        void flush() throws IOException {
            check(cancelled);
            if (size >= SAMPLE_RATE / 5 && energy / size > 0.000002) {
                progress.accept("تبدیل صدا به متن · " + Lexicon.clock(startMillis));
                int threads = Math.min(4, Runtime.getRuntime().availableProcessors());
                String result = decode(handle, audio, size, threads);
                if (result == null) throw new IOException("تبدیل صدا به متن قطع شد.");
                for (String line : result.split("\n")) {
                    int tab = line.indexOf('\t');
                    if (tab < 0) continue;
                    String speech = line.substring(tab + 1).trim();
                    if (speech.isEmpty() || speech.matches("^\\[.*]$")) continue;
                    characters += speech.length();
                    if (characters > Lexicon.MAX_TEXT)
                        throw new IOException("متن خروجی برای این نسخه بیش از حد بلند است. فایل را قسمت‌بندی کن.");
                    lines.add(new Lexicon.Line(speech, startMillis + Long.parseLong(line.substring(0, tab))));
                }
            }
            size = 0;
            energy = 0;
        }
    }
}
