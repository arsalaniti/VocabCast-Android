package dev.vocabcast.mobile;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

final class DraftFile {
    record Draft(String title, List<Lexicon.Line> lines) {}
    private final AtomicFile file;
    DraftFile(Context context) { file = new AtomicFile(new File(context.getFilesDir(),"draft.json")); }

    synchronized void save(String title,List<Lexicon.Line> lines) throws Exception {
        JSONArray content = new JSONArray();
        for (Lexicon.Line line : lines) content.put(new JSONArray().put(line.text()).put(line.millis()));
        JSONObject document = new JSONObject().put("source",title).put("lines",content);
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(document.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(stream);
        } catch (Exception failure) {
            file.failWrite(stream);
            throw failure;
        }
    }

    synchronized Draft load() throws Exception {
        try {
            String contents = Lexicon.read(file.openRead(),Lexicon.MAX_TEXT * 5);
            JSONObject document = new JSONObject(contents);
            JSONArray rows = document.getJSONArray("lines");
            List<Lexicon.Line> lines = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONArray row = rows.getJSONArray(i);
                lines.add(new Lexicon.Line(row.getString(0),row.getLong(1)));
            }
            return new Draft(document.getString("source"),lines);
        } catch (FileNotFoundException missing) { return null; }
    }
    synchronized void clear() { file.delete(); }
    boolean available() { return file.getBaseFile().isFile(); }
}
