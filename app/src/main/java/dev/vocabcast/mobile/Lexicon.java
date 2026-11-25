package dev.vocabcast.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Lexicon {
    static final int MAX_TEXT = 750_000;
    static final List<String> LEVELS = Arrays.asList("A1","A2","B1","B2","C1","C2");
    private static final Pattern WORD = Pattern.compile("[a-z]+(?:['’-][a-z]+)*", Pattern.CASE_INSENSITIVE);
    private static final Pattern TIME = Pattern.compile("(?:(\\d+):)?(\\d{2}):(\\d{2})[.,](\\d{3})\\s+-->");
    private final Map<String,String> levels = new HashMap<>();
    private final Map<String,JSONObject> common = new HashMap<>();
    private final Map<String,List<Meaning>> senses = new HashMap<>();
    private final Set<String> phrases = new HashSet<>();
    private int maxPhrase = 1;

    record Line(String text, long millis) {}
    record Meaning(String id, JSONObject data) {}
    record Candidate(String word, String sense, String level, String persian, String definition,
                     String example, String exampleFa, String literalFa, String usage,
                     String sentence, long millis, int frequency, boolean ambiguous) {
        boolean ready() { return !persian.isEmpty() && !ambiguous; }
        Candidate repeated() {
            return new Candidate(word,sense,level,persian,definition,example,exampleFa,literalFa,usage,
                    sentence,millis,frequency+1,ambiguous);
        }
    }

    Lexicon(InputStream cefr, InputStream octanove, InputStream base, InputStream extra) throws Exception {
        loadLevels(cefr);
        loadLevels(octanove);
        JSONObject regular = new JSONObject(read(base, MAX_TEXT));
        Iterator<String> keys = regular.keys();
        while (keys.hasNext()) {
            String word = keys.next();
            common.put(word, regular.getJSONObject(word));
            phrase(word);
        }
        JSONObject entries = new JSONObject(read(extra, MAX_TEXT)).getJSONObject("entries");
        keys = entries.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject data = entries.getJSONObject(key);
            String word = data.getString("item");
            List<Meaning> choices = senses.get(word);
            if (choices == null) { choices = new ArrayList<>(); senses.put(word, choices); }
            choices.add(new Meaning(key,data));
            phrase(word);
        }
    }

    private void phrase(String word) {
        if (word.contains(" ") && phrases.add(word)) maxPhrase = Math.max(maxPhrase, word.split(" ").length);
    }

    private void loadLevels(InputStream input) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                String[] columns = line.split(",",4);
                if (columns.length < 3 || !LEVELS.contains(columns[2])) continue;
                for (String word : columns[0].toLowerCase(Locale.ROOT).split("/")) {
                    String value = word.trim();
                    String previous = levels.get(value);
                    if (previous == null || LEVELS.indexOf(columns[2]) < LEVELS.indexOf(previous))
                        levels.put(value, columns[2]);
                    phrase(value);
                }
            }
        }
    }

    static String read(InputStream input, int limit) throws IOException {
        if (input == null) throw new IOException("فایل باز نشد.");
        try (InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            char[] buffer = new char[8192];
            StringBuilder output = new StringBuilder();
            for (int count; (count = reader.read(buffer)) != -1;) {
                if (output.length() + count > limit) throw new IOException("متن بیش از حد بلند است. آن را بخش‌بندی کن.");
                output.append(buffer,0,count);
            }
            return output.toString();
        }
    }

    static List<Line> parse(String input) {
        String value = input.replace("\uFEFF","").replace("\r\n","\n").replace('\r','\n').trim();
        List<Line> result = new ArrayList<>();
        boolean subtitle = TIME.matcher(value).find();
        String[] blocks = subtitle ? value.split("\n\\s*\n") : value.split("(?<=[.!?])\\s+|\n+");
        for (String block : blocks) {
            if (subtitle) {
                Matcher timestamp = TIME.matcher(block);
                if (!timestamp.find()) continue;
                int stop = block.indexOf('\n', timestamp.end());
                if (stop < 0) continue;
                String caption = block.substring(stop + 1).replaceAll("<[^>]{1,80}>","").replaceAll("\\s+"," ").trim();
                long h = timestamp.group(1) == null ? 0 : Long.parseLong(timestamp.group(1));
                long m = Long.parseLong(timestamp.group(2)), s = Long.parseLong(timestamp.group(3));
                if (!caption.isEmpty() && m < 60 && s < 60)
                    result.add(new Line(caption, ((h * 60 + m) * 60 + s) * 1000 + Long.parseLong(timestamp.group(4))));
            } else if (!block.trim().isEmpty()) {
                result.add(new Line(block.trim(),-1));
            }
        }
        return result;
    }

    static boolean passes(String itemLevel, int minimum, boolean unknown) {
        int id = LEVELS.indexOf(itemLevel);
        return id == -1 ? unknown : id >= minimum;
    }

    List<Candidate> extract(List<Line> lines) {
        Map<String,Candidate> found = new HashMap<>();
        for (Line line : lines) {
            if (line.text().length() > 8000) {
                // A text without punctuation can be a whole file. Keep sentence excerpts bounded.
                for (String fragment : line.text().split("(?<=\\G.{5000})")) {
                    extractLine(new Line(fragment,line.millis()),found);
                }
            } else {
                extractLine(line,found);
            }
        }
        List<Candidate> output = new ArrayList<>(found.values());
        output.sort(Comparator.comparing(Candidate::ready).reversed()
                .thenComparing(Comparator.comparingInt(Candidate::frequency).reversed())
                .thenComparing(Candidate::word));
        return output;
    }

    private void extractLine(Line line, Map<String,Candidate> found) {
        Matcher matcher = WORD.matcher(line.text());
        List<String> actual = new ArrayList<>();
        List<String> normalized = new ArrayList<>();
        List<Integer> starts = new ArrayList<>(), ends = new ArrayList<>();
        while (matcher.find()) {
            String token = matcher.group().toLowerCase(Locale.ROOT).replace('’','\'');
            actual.add(token);
            normalized.add(lemma(token));
            starts.add(matcher.start());
            ends.add(matcher.end());
        }
        Set<String> context = new HashSet<>(normalized);
        context.addAll(actual);
        for (int i = 0; i < actual.size(); i++) {
            String word = normalized.get(i);
            if (known(word) || word.length() > 2) append(word,line,context,found);
            String original = actual.get(i);
            String basic = word;
            for (int j = i + 1; j < actual.size() && j < i + maxPhrase; j++) {
                if (!line.text().substring(ends.get(j - 1),starts.get(j)).matches("\\s+")) break;
                original += " " + actual.get(j);
                basic += " " + normalized.get(j);
                if (phrases.contains(original)) append(original,line,context,found);
                else if (phrases.contains(basic)) append(basic,line,context,found);
            }
        }
    }

    private boolean known(String word) { return levels.containsKey(word) || common.containsKey(word) || senses.containsKey(word); }

    private String lemma(String word) {
        if (senses.containsKey(word) || common.containsKey(word) || word.length() < 4) return word;
        String[] suffixes = {"ies","ing","ied","ed","es","s"};
        for (String suffix : suffixes) {
            if (!word.endsWith(suffix) || word.length() <= suffix.length() + 2) continue;
            String root = word.substring(0, word.length() - suffix.length());
            String[] alternatives = suffix.equals("ies") || suffix.equals("ied")
                    ? new String[]{root + "y"} : new String[]{root,root + "e"};
            for (String variant : alternatives) if (common.containsKey(variant) || senses.containsKey(variant)) return variant;
            if (!known(word)) for (String variant : alternatives) if (known(variant)) return variant;
        }
        return word;
    }

    private void append(String word, Line line, Set<String> context, Map<String,Candidate> found) {
        List<Meaning> matched = new ArrayList<>();
        List<Meaning> choices = senses.get(word);
        if (choices != null) for (Meaning meaning : choices) {
            if (fits(meaning.data(), line.text(), context)) matched.add(meaning);
        }
        JSONObject base = common.get(word);
        boolean ambiguous = matched.size() > 1;
        String id = word;
        JSONObject data = null;
        if (matched.size() == 1) {
            id = matched.get(0).id();
            data = matched.get(0).data();
            ambiguous = data.optBoolean("ambiguous");
        } else if (!ambiguous && base != null && fits(base,line.text(),context)) {
            data = base;
            ambiguous = base.optBoolean("ambiguous");
        } else if (choices != null || base != null) ambiguous = true;
        if (ambiguous) id += ":" + line.text().toLowerCase(Locale.ROOT);
        String key = word + "\t" + id;
        Candidate last = found.get(key);
        if (last != null) {
            found.put(key,last.repeated());
            return;
        }
        found.put(key, new Candidate(word,id,levels.getOrDefault(word,"Unknown"),field(data,"persian"),
                field(data,"definition"),field(data,"example"),field(data,"example_fa"),field(data,"literal_fa"),
                field(data,"usage_note"),line.text(),line.millis(),1,ambiguous));
    }

    private static String field(JSONObject data,String key) { return data == null ? "" : data.optString(key); }

    private static boolean fits(JSONObject data,String sentence,Set<String> context) {
        if (contains(data.optJSONArray("exclude_context"),context)) return false;
        JSONArray required = data.optJSONArray("require_context");
        if (required != null && !contains(required,context)) return false;
        if (matches(data.optJSONArray("exclude_patterns"),sentence)) return false;
        JSONArray patterns = data.optJSONArray("require_patterns");
        return patterns == null || matches(patterns,sentence);
    }

    private static boolean contains(JSONArray values,Set<String> context) {
        if (values != null) for (int i=0;i<values.length();i++) if (context.contains(values.optString(i))) return true;
        return false;
    }

    private static boolean matches(JSONArray patterns,String sentence) {
        if (patterns != null) for (int i=0;i<patterns.length();i++) {
            if (Pattern.compile(patterns.optString(i),Pattern.CASE_INSENSITIVE).matcher(sentence).find()) return true;
        }
        return false;
    }

    static String clock(long ms) {
        if (ms < 0) return "";
        long seconds = ms / 1000;
        return String.format(Locale.ROOT,"%02d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60);
    }
}
