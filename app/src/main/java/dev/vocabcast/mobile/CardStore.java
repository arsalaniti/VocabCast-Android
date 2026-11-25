package dev.vocabcast.mobile;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import io.github.openspacedrepetition.Card;
import io.github.openspacedrepetition.Rating;
import io.github.openspacedrepetition.Scheduler;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

final class CardStore extends SQLiteOpenHelper {
    private final Scheduler scheduler = Scheduler.builder().enableFuzzing(false).build();

    record Fields(String word, String sense, String level, String persian, String definition, String source,
                  String sentence, String translation, String example, String exampleFa, String literalFa,
                  String usage, long millis) {
        Fields edited(String meaning, String translated, String exampleTranslated) {
            return new Fields(word,sense,level,meaning,definition,source,sentence,translated,
                    example,exampleTranslated,literalFa,usage,millis);
        }
    }
    record Saved(long id, Fields fields, long due, String schedule) {}

    CardStore(Context context) { super(context,"vocabcast.db",null,1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE cards(id INTEGER PRIMARY KEY,word TEXT NOT NULL,sense TEXT NOT NULL,level TEXT NOT NULL,"
                + "persian TEXT NOT NULL,definition TEXT NOT NULL,source TEXT NOT NULL,sentence TEXT NOT NULL,"
                + "translation TEXT NOT NULL,example TEXT NOT NULL,example_fa TEXT NOT NULL,literal_fa TEXT NOT NULL,"
                + "usage TEXT NOT NULL,millis INTEGER NOT NULL,due INTEGER NOT NULL,schedule TEXT NOT NULL,"
                + "UNIQUE(word,sense,source,sentence))");
        db.execSQL("CREATE INDEX cards_due ON cards(due)");
        db.execSQL("CREATE TABLE reviews(id INTEGER PRIMARY KEY,card INTEGER NOT NULL,at INTEGER NOT NULL,"
                + "rating TEXT NOT NULL,log TEXT NOT NULL, FOREIGN KEY(card) REFERENCES cards(id) ON DELETE CASCADE)");
    }
    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }
    @Override public void onUpgrade(SQLiteDatabase db,int previous,int current) {
        throw new IllegalStateException("Unsupported storage version " + previous);
    }

    private ContentValues values(Fields f) {
        ContentValues values = new ContentValues();
        values.put("word",f.word()); values.put("sense",f.sense()); values.put("level",f.level());
        values.put("persian",f.persian()); values.put("definition",f.definition()); values.put("source",f.source());
        values.put("sentence",f.sentence()); values.put("translation",f.translation()); values.put("example",f.example());
        values.put("example_fa",f.exampleFa()); values.put("literal_fa",f.literalFa());
        values.put("usage",f.usage()); values.put("millis",f.millis());
        return values;
    }

    int insert(List<Fields> fields) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        int count = 0;
        try {
            for (Fields f : fields) {
                ContentValues values = values(f);
                Card card = Card.builder().build();
                values.put("due",card.getDue().toEpochMilli());
                values.put("schedule",card.toJson());
                if (db.insertWithOnConflict("cards",null,values,SQLiteDatabase.CONFLICT_IGNORE) >= 0) count++;
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        return count;
    }

    void edit(long id,Fields fields) {
        getWritableDatabase().update("cards",values(fields),"id=?",new String[]{Long.toString(id)});
    }

    int size() { return count("SELECT COUNT(*) FROM cards",null); }
    int dueCount() {
        return count("SELECT COUNT(*) FROM cards WHERE due<=?",new String[]{Long.toString(System.currentTimeMillis())});
    }
    private int count(String sql,String[] args) {
        try (Cursor c = getReadableDatabase().rawQuery(sql,args)) { return c.moveToFirst() ? c.getInt(0) : 0; }
    }

    List<Saved> list(String query,String source,int limit,int offset,boolean due) {
        List<Saved> result = new ArrayList<>();
        StringBuilder where = new StringBuilder("1=1");
        List<String> arguments = new ArrayList<>();
        if (!query.trim().isEmpty()) {
            where.append(" AND (instr(lower(word),lower(?))>0 OR instr(persian,?)>0 OR instr(source,?)>0)");
            arguments.add(query); arguments.add(query); arguments.add(query);
        }
        if (source != null) { where.append(" AND source=?"); arguments.add(source); }
        if (due) { where.append(" AND due<=?"); arguments.add(Long.toString(System.currentTimeMillis())); }
        try (Cursor c = getReadableDatabase().query("cards",null,where.toString(),arguments.toArray(new String[0]),
                null,null,due ? "due ASC,id ASC" : "id DESC",offset + "," + limit)) {
            while (c.moveToNext()) {
                Fields f = new Fields(str(c,"word"),str(c,"sense"),str(c,"level"),str(c,"persian"),
                        str(c,"definition"),str(c,"source"),str(c,"sentence"),str(c,"translation"),
                        str(c,"example"),str(c,"example_fa"),str(c,"literal_fa"),str(c,"usage"),num(c,"millis"));
                result.add(new Saved(num(c,"id"),f,num(c,"due"),str(c,"schedule")));
            }
        }
        return result;
    }

    List<String> sources() {
        List<String> sources = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT DISTINCT source FROM cards ORDER BY source",null)) {
            while (c.moveToNext()) sources.add(c.getString(0));
        }
        return sources;
    }

    void rate(Saved saved,Rating rating) {
        SQLiteDatabase db = getWritableDatabase();
        if (saved.due() > System.currentTimeMillis()) return;
        db.beginTransaction();
        try {
            var result = scheduler.reviewCard(Card.fromJson(saved.schedule()),rating);
            ContentValues values = new ContentValues();
            values.put("due",result.card().getDue().toEpochMilli());
            values.put("schedule",result.card().toJson());
            if (db.update("cards",values,"id=? AND schedule=?",new String[]{Long.toString(saved.id()),saved.schedule()}) == 1) {
                ContentValues log = new ContentValues();
                log.put("card",saved.id());
                log.put("at",Instant.now().toEpochMilli());
                log.put("rating",rating.name());
                log.put("log",result.reviewLog().toJson());
                db.insertOrThrow("reviews",null,log);
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    private static long num(Cursor c,String field) { return c.getLong(c.getColumnIndexOrThrow(field)); }
    private static String str(Cursor c,String field) { return c.getString(c.getColumnIndexOrThrow(field)); }
}
