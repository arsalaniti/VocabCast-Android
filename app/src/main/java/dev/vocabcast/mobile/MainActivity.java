package dev.vocabcast.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import io.github.openspacedrepetition.Rating;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final int MEDIA=10, TEXT=11, EXPORT=12;
    private static final int INK=0xff172e2a, QUIET=0xff48615a, ACCENT=0xff22634f,
            MINT=0xffdfeedf, BACK=0xfff5f7f2, WHITE=Color.WHITE;
    private static final int PAGE=36;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private CardStore cards;
    private DraftFile drafts;
    private Lexicon lexicon;
    private Typeface fa;
    private TextToSpeech speech;
    private boolean speechReady, busy;
    private LinearLayout root, content;
    private TextView taskStatus;
    private ScrollView scroll;
    private String screen="home", source="", filterSource, libraryQuery="", previewQuery="";
    private int minimum=2, previewOffset, libraryOffset;
    private boolean unknown=true;
    private List<Lexicon.Candidate> candidates = new ArrayList<>();
    private final Map<Lexicon.Candidate,CardStore.Fields> approved = new LinkedHashMap<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        cards=new CardStore(this);
        drafts=new DraftFile(this);
        fa=Typeface.createFromAsset(getAssets(),"Vazirmatn-Regular.ttf");
        showHome();
    }
    @Override protected void onDestroy() {
        stopped.set(true);
        worker.shutdownNow();
        if (speech != null) speech.shutdown();
        super.onDestroy();
    }
    @Override public void onBackPressed() {
        if (busy) { stopped.set(true); return; }
        if (!screen.equals("home")) showHome(); else super.onBackPressed();
    }

    private int dp(float value) { return Math.round(value*getResources().getDisplayMetrics().density); }
    private GradientDrawable fill(int color,int radius) {
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    private LinearLayout column() {
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        return box;
    }
    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }
    private TextView label(String value,int size,int color,boolean english) {
        TextView label=new TextView(this);
        label.setText(value); label.setTextSize(size); label.setTextColor(color);
        label.setGravity(english ? Gravity.LEFT : Gravity.RIGHT);
        label.setTextDirection(english ? View.TEXT_DIRECTION_LTR : View.TEXT_DIRECTION_RTL);
        if (!english) label.setTypeface(fa);
        label.setLineSpacing(dp(3),1);
        return label;
    }
    private EditText input(String hint,String value,boolean english,boolean multi) {
        EditText field=new EditText(this);
        field.setText(value);field.setHint(hint);field.setTextColor(INK);field.setHintTextColor(QUIET);
        field.setTextSize(15);field.setPadding(dp(12),dp(9),dp(12),dp(9));
        field.setGravity(Gravity.TOP | (english ? Gravity.LEFT : Gravity.RIGHT));
        field.setTextDirection(english ? View.TEXT_DIRECTION_LTR : View.TEXT_DIRECTION_RTL);
        if (!english) field.setTypeface(fa);
        field.setInputType(InputType.TYPE_CLASS_TEXT|(multi?InputType.TYPE_TEXT_FLAG_MULTI_LINE:0));
        if (multi) { field.setMinLines(3); field.setMaxLines(8); } else field.setSingleLine(true);
        field.setBackground(fill(BACK,12));
        return field;
    }
    private Button button(String title, boolean primary, Runnable action) {
        Button b = new Button(this);
        b.setAllCaps(false); b.setText(title); b.setTextSize(14); b.setTypeface(fa);
        b.setTextColor(primary?WHITE:INK); b.setBackgroundTintList(ColorStateList.valueOf(primary?ACCENT:MINT));
        b.setMinHeight(dp(48)); b.setPadding(dp(12),dp(2),dp(12),dp(2));
        b.setOnClickListener(view -> action.run());
        return b;
    }
    private void add(LinearLayout parent,View view,int gap) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin=dp(gap);
        parent.addView(view,lp);
    }
    private void equal(LinearLayout parent,View view) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
        lp.setMarginStart(dp(3)); lp.setMarginEnd(dp(3));
        parent.addView(view,lp);
    }
    private LinearLayout panel() {
        LinearLayout p=column(); p.setPadding(dp(16),dp(15),dp(16),dp(12)); p.setBackground(fill(WHITE,20));
        add(content,p,12);
        return p;
    }
    private void shell(String name,String title,String subtitle,boolean navigation) {
        screen=name;
        root=column(); root.setBackgroundColor(BACK);
        LinearLayout mast=row(); mast.setPadding(dp(18),dp(8),dp(18),dp(8));
        TextView nameView=label("VocabCast",19,INK,true);
        nameView.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        mast.addView(nameView,new LinearLayout.LayoutParams(0,-2,1));
        TextView version=label("نسخهٔ آزمایشی",12,QUIET,false);
        mast.addView(version);
        add(root,mast,0);
        scroll=new ScrollView(this);scroll.setFillViewport(true);
        content=column();content.setPadding(dp(18),dp(10),dp(18),dp(16));
        scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if (navigation) {
            LinearLayout nav = row(); nav.setPadding(dp(9),dp(3),dp(9),dp(8));nav.setBackgroundColor(WHITE);
            equal(nav,button("خانه",name.equals("home"),this::showHome));
            equal(nav,button("کارت‌ها",name.equals("library"),() -> {libraryOffset=0;showLibrary();}));
            equal(nav,button("مرور",name.equals("review"),this::showReview));
            root.addView(nav);
        }
        setContentView(root);
        add(content,label(title,29,INK,false),4);
        if (!subtitle.isEmpty()) add(content,label(subtitle,14,QUIET,false),16);
    }

    private void showHome() {
        shell("home","واژه‌ها را در بافت یاد بگیر",
                "از محتوای انگلیسی خودت کارت مرور بساز.",true);
        LinearLayout stats=panel();
        add(stats,label(cards.dueCount()+" کارت آمادهٔ مرور  ·  "+cards.size()+" کارت ذخیره‌شده",16,ACCENT,false),8);
        add(stats,button("مرور امروز",true,this::showReview),0);
        LinearLayout imports=panel();
        add(imports,label("از یک منبع تازه شروع کن",19,INK,false),4);
        add(imports,button("انتخاب فایل صوتی یا ویدیو",true,() -> pick(MEDIA)),4);
        add(imports,button("انتخاب متن یا زیرنویس  TXT / SRT / VTT",false,() -> pick(TEXT)),4);
        add(imports,button("واردکردن متن انگلیسی",false,this::pasteText),4);
        if (!candidates.isEmpty()) add(imports,button("ادامهٔ پیش‌نمایش قبلی",false,this::showPreview),4);
        else if (drafts.available()) add(imports,button("ادامهٔ پیش‌نمایش قبلی",false,this::restoreDraft),4);
        add(imports,button("آزمون با یک متن نمونه",false,() -> analyze("نمونهٔ VocabCast", Lexicon.parse(
                "We need more evidence before we draw a conclusion. The change was significant. Consistent practice can improve comprehension. We can carry out the plan."))),2);
        add(content,button("مدل‌ها و خروجی",false,this::showSettings),4);
        add(content,label("فایل‌های رسانه‌ای روی گوشی پردازش می‌شوند. مدل‌های اختیاری از داخل برنامه دانلود می‌شوند.",13,QUIET,false),3);
    }

    private void pick(int request) {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        if(request==MEDIA) i.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"audio/*","video/*"});
        startActivityForResult(i,request);
    }
    private String displayName(Uri uri) {
        try (var row=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(row!=null && row.moveToFirst() && row.getString(0)!=null) return row.getString(0);
        } catch(Exception ignored) {}
        return "منبع بدون نام";
    }
    @Override protected void onActivityResult(int code,int result,Intent data) {
        super.onActivityResult(code,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        if(code==EXPORT) { export(uri); return; }
        String title=displayName(uri);
        if(code==TEXT) work("خواندن متن",() -> {
            return prepare(title, Lexicon.parse(Lexicon.read(getContentResolver().openInputStream(uri),Lexicon.MAX_TEXT)),true);
        }, rows -> openPreview(title,rows));
        if(code==MEDIA) {
            if(MediaTranscriber.model(this).length()==MediaTranscriber.MODEL_BYTES) importMedia(uri,title);
            else askSpeechModel(() -> importMedia(uri,title));
        }
    }
    private void importMedia(Uri uri,String title) {
        work("تبدیل گفتار به متن",() -> {
            List<Lexicon.Line> lines = MediaTranscriber.transcribe(this,uri,stopped::get,this::status);
            return prepare(title,lines,true);
        }, rows->openPreview(title,rows));
    }
    private void askSpeechModel(Runnable next) {
        dialog("مدل گفتار انگلیسی","برای تبدیل صدا روی گوشی، یک‌بار حدود ۳۲ مگابایت دانلود لازم است.",
                "دانلود مدل",() -> work("دانلود مدل گفتار",() -> {
                    MediaTranscriber.download(this,stopped::get,this::status);return true;
                }, ok->next.run()));
    }
    private void pasteText() {
        LinearLayout body=column();body.setPadding(dp(17),dp(8),dp(17),0);
        EditText title=input("نام منبع","",false,false);
        EditText text=input("متن انگلیسی را وارد کن","",true,true);
        add(body,title,10);add(body,text,8);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("متن انگلیسی").setView(body)
                .setNegativeButton("بازگشت",null).setPositiveButton("استخراج",null).create();
        d.setOnShowListener(x->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=text.getText().toString();
            if(value.trim().isEmpty() || value.length()>Lexicon.MAX_TEXT) {text.setError("متن انگلیسی با طول مناسب وارد کن.");return;}
            String name=title.getText().toString().trim();
            d.dismiss();analyze(name.isEmpty()?"متن شخصی":name,Lexicon.parse(value));
        }));
        d.show();
    }
    private void restoreDraft() {
        work("بازکردن پیش‌نمایش",()-> {
            DraftFile.Draft draft=drafts.load();
            if(draft==null) throw new IOException("پیش‌نمایشی برای ادامه پیدا نشد.");
            return new Preview(draft.title(),prepare(draft.title(),draft.lines(),false));
        }, result->openPreview(result.source(),result.rows()));
    }
    private record Preview(String source,List<Lexicon.Candidate> rows) {}
    private void analyze(String title,List<Lexicon.Line> lines) {
        work("استخراج واژه‌ها",()->prepare(title,lines,true),rows->openPreview(title,rows));
    }
    private List<Lexicon.Candidate> prepare(String title,List<Lexicon.Line> lines,boolean save) throws Exception {
        MediaTranscriber.check(stopped::get);
        status("استخراج واژه‌ها و عبارت‌ها");
        if(lexicon==null) {
            var a=getAssets();
            lexicon=new Lexicon(a.open("cefrj.csv"),a.open("octanove.csv"),a.open("bilingual.json"),a.open("bilingual_senses.json"));
        }
        List<Lexicon.Candidate> rows=lexicon.extract(lines);
        if(rows.isEmpty()) throw new IOException("واژهٔ انگلیسی در متن پیدا نشد.");
        MediaTranscriber.check(stopped::get);
        if(save) drafts.save(title,lines);
        return rows;
    }
    private void openPreview(String title,List<Lexicon.Candidate> rows) {
        source=title;candidates=rows;approved.clear();previewOffset=0;previewQuery=""; showPreview();
    }
    private void showPreview() {
        shell("preview","پیش‌نمایش واژه‌ها",source,false);
        LinearLayout filters=panel();
        Spinner spinner=new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,Lexicon.LEVELS));
        spinner.setSelection(minimum);
        CheckBox showUnknown=new CheckBox(this);showUnknown.setText("سطح نامشخص");showUnknown.setTypeface(fa);showUnknown.setChecked(unknown);
        LinearLayout controls=row();equal(controls,label("حداقل سطح",14,QUIET,false));
        equal(controls,spinner);equal(controls,showUnknown);add(filters,controls,6);
        EditText search=input("جست‌وجوی واژه یا معنی",previewQuery,false,false);
        add(filters,search,4);
        add(filters,button("اعمال فیلتر و جست‌وجو",false,()->{
            minimum=spinner.getSelectedItemPosition();unknown=showUnknown.isChecked();
            previewQuery=search.getText().toString().trim();previewOffset=0;showPreview();
        }),2);
        LinearLayout actions=row();
        equal(actions,button("خانه",false,()->{if(approved.isEmpty())showHome();else dialog("بازگشت به خانه",
                "واژه‌های تأییدشده‌ای که هنوز ذخیره نشده‌اند در این نشست باقی می‌مانند.","بازگشت",this::showHome);}));
        equal(actions,button("ذخیرهٔ "+approved.size()+" کارت",true,this::saveApproved));
        add(content,actions,6);
        add(content,label("روی واژه بزن، معنی را بازبینی کن و همان کارت را تأیید کن.",13,QUIET,false),12);
        List<Lexicon.Candidate> visible=new ArrayList<>();
        String query=previewQuery.toLowerCase(Locale.ROOT);
        for(var c:candidates) if(Lexicon.passes(c.level(),minimum,unknown)
                && (c.word().contains(query)||c.persian().contains(query))) visible.add(c);
        add(content,label(visible.size()+" واژه در این فیلتر · "+approved.size()+" تأییدشده",14,ACCENT,false),9);
        for(int i=previewOffset;i<Math.min(visible.size(),previewOffset+PAGE);i++) {
            var c=visible.get(i);
            var item=panel();
            add(item,label(c.word()+"   ·   "+c.level(),20,INK,true),3);
            String meaning=c.persian().isEmpty()?"معنی فارسی نیاز به بررسی دارد":c.persian();
            add(item,label(meaning,14,QUIET,false),4);
            String state=approved.containsKey(c)?"ویرایش کارت تأییدشده":c.ambiguous()?"بررسی معنی چندپهلو":"بازبینی کارت";
            add(item,button(state,false,()->editCandidate(c)),0);
        }
        pageButtons(previewOffset,visible.size(),offset->{previewOffset=offset;showPreview();});
    }
    private void editCandidate(Lexicon.Candidate c) {
        var fields = approved.get(c);
        if(fields==null) fields=new CardStore.Fields(c.word(),c.sense(),c.level(),
                c.ambiguous()?"":c.persian(),c.ambiguous()?"":c.definition(),source,c.sentence(),"",
                c.ambiguous()?"":c.example(),c.ambiguous()?"":c.exampleFa(),
                c.ambiguous()?"":c.literalFa(),c.ambiguous()?"":c.usage(),c.millis());
        editor(fields,true,changed->{approved.put(c,changed);showPreview();},
                ()->{approved.remove(c);showPreview();});
    }
    private void editor(CardStore.Fields fields,boolean preview,Consumer<CardStore.Fields> save,Runnable remove) {
        ScrollView dialogScroll=new ScrollView(this);
        LinearLayout form=column();form.setPadding(dp(18),0,dp(18),dp(12));
        dialogScroll.addView(form);
        add(form,label(fields.word()+" · "+fields.level(),20,INK,true),5);
        add(form,label(fields.sentence(),15,INK,true),8);
        if(!fields.definition().isEmpty())add(form,label(fields.definition(),14,QUIET,true),7);
        EditText meaning=input("معنی فارسی این واژه در جمله",fields.persian(),false,true);
        EditText sentence=input("ترجمهٔ فارسی جمله، اختیاری",fields.translation(),false,true);
        EditText example=input("ترجمهٔ فارسی مثال، اختیاری",fields.exampleFa(),false,true);
        add(form,label("معنی فارسی را با جمله تطبیق بده.",13,QUIET,false),5);
        add(form,meaning,8);add(form,sentence,8);
        if(!fields.example().isEmpty()) {
            add(form,label(fields.example(),14,INK,true),5);add(form,example,8);
        }
        TextView hint=label("پیشنهاد مدل ممکن است با معنای جمله متفاوت باشد.",12,QUIET,false);
        add(form,hint,7);
        Button suggestion=button("پیشنهاد با Google Translate",false,()->{});
        add(form,suggestion,7);
        TextView attribution=label("Powered by Google Translate",12,QUIET,true);
        attribution.setVisibility(View.GONE);
        add(form,attribution,5);
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("بازبینی فلش‌کارت").setView(dialogScroll)
                .setNegativeButton("بازگشت",null).setPositiveButton(preview?"تأیید کارت":"ثبت تغییر",null);
        if(preview) builder.setNeutralButton("کنار گذاشتن",(d,w)->remove.run());
        AlertDialog dialog=builder.create();
        dialog.setOnShowListener(x -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String persian=trim(meaning);
            if(!persian.matches("(?s).*[\\u0621-\\u063a\\u0641-\\u064a\\u067e\\u0686\\u0698\\u06a9\\u06af\\u06cc].*")){
                meaning.setError("معنی فارسی را وارد کن.");return;
            }
            dialog.dismiss();save.accept(fields.edited(persian,trim(sentence),trim(example)));
        }));
        suggestion.setOnClickListener(v -> {
            if(busy) return;
            suggestion.setEnabled(false);
            hint.setText("در حال آماده‌کردن پیشنهاد…");
            var inputFields=fields.edited(trim(meaning),trim(sentence),trim(example));
            worker.execute(()->{
                try {
                    var value=PersianTranslator.suggest(inputFields);
                    runOnUiThread(()->{
                        if(!dialog.isShowing()) return;
                        if(trim(meaning).isEmpty())meaning.setText(value.persian());
                        if(trim(sentence).isEmpty())sentence.setText(value.translation());
                        if(trim(example).isEmpty())example.setText(value.exampleFa());
                        attribution.setVisibility(View.VISIBLE);
                        hint.setText("پیشنهاد ماشینی آماده است. معنی را با جمله بررسی کن.");
                        suggestion.setEnabled(true);
                    });
                } catch(Exception e) {
                    runOnUiThread(()->{
                        if(!dialog.isShowing())return;
                        hint.setText("مدل آماده نیست یا ترجمه ناموفق بود. از تنظیمات مدل ترجمه را دانلود کن.");
                        suggestion.setEnabled(true);
                    });
                }
            });
        });
        dialog.show();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }
    private static String trim(EditText t) { return t.getText().toString().trim(); }

    private void saveApproved() {
        if(approved.isEmpty()){toast("ابتدا دست‌کم یک کارت را بازبینی و تأیید کن.");return;}
        ArrayList<CardStore.Fields> batch=new ArrayList<>(approved.values());
        work("ذخیرهٔ کارت‌ها",()->{int count=cards.insert(batch);drafts.clear();return count;}, count->{
            approved.clear();candidates.clear();toast(count+" کارت تازه ذخیره شد.");
            libraryQuery="";filterSource=null;libraryOffset=0;showLibrary();
        });
    }
    private void showLibrary() {
        shell("library","کارت‌های من","معنی، مثال و جملهٔ منبع را مرور یا اصلاح کن.",true);
        LinearLayout filters=panel();
        EditText search=input("جست‌وجوی واژه، معنی یا نام منبع",libraryQuery,false,false);
        add(filters,search,5);
        List<String> sources=new ArrayList<>(); sources.add("همهٔ منابع"); sources.addAll(cards.sources());
        Spinner spinner=new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,sources));
        int selected=filterSource==null?0:sources.indexOf(filterSource);
        spinner.setSelection(Math.max(0,selected));
        add(filters,spinner,4);
        add(filters,button("اعمال فیلتر",false,()->{
            libraryQuery=trim(search);filterSource=spinner.getSelectedItemPosition()==0?null:(String)spinner.getSelectedItem();
            libraryOffset=0;showLibrary();
        }),0);
        var saved=cards.list(libraryQuery,filterSource,PAGE+1,libraryOffset,false);
        if(saved.isEmpty())add(content,label("کارتی برای نمایش پیدا نشد.",15,QUIET,false),10);
        for(int i=0;i<Math.min(saved.size(),PAGE);i++){
            var card=saved.get(i);
            var box=panel();add(box,label(card.fields().word()+"  ·  "+card.fields().level(),20,INK,true),2);
            add(box,label(card.fields().persian(),15,INK,false),5);
            add(box,button("مشاهده و ویرایش",false,()->editor(card.fields(),false,changed->{
                cards.edit(card.id(),changed);showLibrary();
            },()->{})),0);
        }
        pageButtons(libraryOffset,libraryOffset+saved.size(),offset->{libraryOffset=offset;showLibrary();});
    }

    private void pageButtons(int offset,int count,Consumer<Integer> moved) {
        if(offset==0 && count<=PAGE)return;
        LinearLayout buttons=row();
        if(offset>0) equal(buttons,button("قبلی",false,()->moved.accept(Math.max(0,offset-PAGE))));
        if(offset+PAGE<count) equal(buttons,button("بعدی",false,()->moved.accept(offset+PAGE)));
        add(content,buttons,0);
    }
    private void showReview(){
        var due=cards.list("",null,1,0,true);
        shell("review","مرور امروز",cards.dueCount()+" کارت آمادهٔ مرور",true);
        if(due.isEmpty()) {
            var panel=panel();
            add(panel,label("برای این لحظه کارتی در صف نیست.",16,INK,false),9);
            add(panel,button("رفتن به کارت‌ها",false,this::showLibrary),0);return;
        }
        reviewCard(due.get(0),false);
    }
    private void reviewCard(CardStore.Saved card,boolean revealed) {
        content.removeViews(2,Math.max(0,content.getChildCount()-2));
        var f=card.fields();
        LinearLayout box=panel();
        add(box,label(f.word(),34,INK,true),4);
        add(box,label(f.level(),14,ACCENT,true),12);
        add(box,button("شنیدن تلفظ",false,()->pronounce(f.word())),5);
        if(!revealed) {add(box,button("نمایش پاسخ",true,()->reviewCard(card,true)),0);return;}
        add(box,label(f.persian(),20,INK,false),8);
        if(!f.definition().isEmpty())add(box,label(f.definition(),14,QUIET,true),9);
        add(box,label(f.sentence(),16,INK,true),5);
        if(!f.translation().isEmpty())add(box,label(f.translation(),15,QUIET,false),7);
        if(!f.example().isEmpty())add(box,label(f.example(),14,INK,true),4);
        if(!f.exampleFa().isEmpty())add(box,label(f.exampleFa(),14,QUIET,false),6);
        if(!f.literalFa().isEmpty())add(box,label(f.literalFa(),14,QUIET,false),6);
        if(!f.usage().isEmpty())add(box,label(f.usage(),14,QUIET,false),6);
        add(box,label(f.source()+"  "+Lexicon.clock(f.millis()),13,QUIET,false),5);
        LinearLayout choices=row();
        equal(choices,button("دوباره",false,()->rate(card,Rating.AGAIN)));
        equal(choices,button("سخت",false,()->rate(card,Rating.HARD)));
        equal(choices,button("خوب",true,()->rate(card,Rating.GOOD)));
        equal(choices,button("آسان",false,()->rate(card,Rating.EASY)));
        add(content,choices,0);
    }
    private void rate(CardStore.Saved card,Rating rating) {
        cards.rate(card,rating);showReview();
    }
    private void pronounce(String word) {
        if(speechReady){speech.speak(word,TextToSpeech.QUEUE_FLUSH,null,"word");return;}
        if(speech==null) speech=new TextToSpeech(this,result->{
            if(result==TextToSpeech.SUCCESS && speech!=null) {
                var voices=speech.getVoices();
                if(voices!=null)for(var voice:voices) {
                    if(!voice.isNetworkConnectionRequired()&&voice.getLocale().equals(Locale.US)
                            &&speech.setVoice(voice)==TextToSpeech.SUCCESS){speechReady=true;break;}
                }
            }
            if(speechReady)speech.speak(word,TextToSpeech.QUEUE_FLUSH,null,"word");
            else toast("صدای آفلاین انگلیسی روی گوشی آماده نیست.");
        });
        else toast("صدای آفلاین انگلیسی روی گوشی آماده نیست.");
    }
    private void showSettings() {
        shell("settings","مدل‌ها و خروجی","دادهٔ مطالعه در فضای خصوصی برنامه می‌ماند.",true);
        LinearLayout models=panel();
        boolean speechInstalled=MediaTranscriber.model(this).length()==MediaTranscriber.MODEL_BYTES;
        add(models,label(speechInstalled?"مدل گفتار دانلود شده است":"مدل گفتار آمادهٔ دانلود · حدود ۳۲ مگابایت",16,INK,false),6);
        if(!speechInstalled)add(models,button("دانلود مدل گفتار",false,()->askSpeechModel(this::showSettings)),4);
        else add(models,button("حذف مدل گفتار",false,()->dialog("حذف مدل گفتار",
                "برای تبدیل دوبارهٔ صدا باید مدل را دوباره دانلود کنی.","حذف",()->{
                    MediaTranscriber.model(this).delete();showSettings();
                })),4);
        add(models,label("مدل اختیاری Google Translate با ML Kit روی دستگاه اجرا می‌شود. هر مدل زبان حدود ۳۰ مگابایت است. سرویس ممکن است آمار کارایی و استفاده از SDK را برای گوگل بفرستد.",14,QUIET,false),6);
        add(models,button("آماده‌سازی مدل ترجمه",false,()->dialog("مدل ترجمهٔ فارسی",
                "حدود ۱۰۰ مگابایت فضای خالی در نظر بگیر. مدل‌ها از راه ML Kit گرفته می‌شوند و ممکن است به خدمات گوگل روی گوشی نیاز باشد.","دانلود",()->
                        work("دانلود مدل ترجمه",()->{PersianTranslator.download();return true;},
                                value->{showSettings();toast("مدل ترجمه آماده است.");}))),4);
        add(content,button("خروجی کارت‌ها برای Anki / TSV",true,()->{
            if(cards.size()==0){toast("هنوز کارتی ذخیره نشده است.");return;}
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/tab-separated-values").putExtra(Intent.EXTRA_TITLE,"VocabCast.tsv"),EXPORT);
        }),4);
        add(content,button("دربارهٔ نسخه و منابع",false,()->new AlertDialog.Builder(this)
                .setTitle("VocabCast · 0.1.0-beta.1").setMessage(
                    "نسخهٔ آزمایشی اندروید\n\nگفتار: Whisper.cpp tiny.en\nمرور: Java-FSRS 1.0.0\n"
                    +"سطح واژه: CEFR-J 1.5 / Octanove Labs 1.0 (تقریبی)\nپیشنهاد ترجمه: Google Translate با ML Kit روی دستگاه\n\n"
                    +"پیشنهادهای Google Translate تضمین دقت، قابلیت اتکا یا تناسب برای کاربرد خاص ندارند. معنی را پیش از ذخیره بررسی کن.\n\nذخیرهٔ کارت، تاریخچه و فایل خروجی محلی است. TSV فقط محتوای کارت را صادر می‌کند.")
                .setPositiveButton("بستن",null).show()),4);
    }
    private void export(Uri target) {
        work("ساخت خروجی کارت‌ها",()->{
            var stream=getContentResolver().openOutputStream(target,"wt");
            if(stream==null)throw new IOException("فایل خروجی باز نشد.");
            try(OutputStreamWriter output=new OutputStreamWriter(stream,StandardCharsets.UTF_8)) {
                output.write("#separator:tab\n#html:false\n#columns:English\tPersian\tSource sentence\tTranslation\tSource\tTime\tCEFR\tDefinition\tExample\tExample translation\n");
                for(int page=0;;page+=100){
                    var items=cards.list("",null,100,page,false);
                    for(var item:items){
                        var f=item.fields();
                        String[] columns={f.word(),f.persian(),f.sentence(),f.translation(),f.source(),
                                Lexicon.clock(f.millis()),f.level(),f.definition(),f.example(),f.exampleFa()};
                        for(int i=0;i<columns.length;i++)columns[i]=columns[i].replace('\t',' ').replace('\n',' ').replace('\r',' ');
                        output.write(String.join("\t",columns));output.write('\n');
                    }
                    if(items.size()<100)break;
                }
            }
            return true;
        },ok->{showSettings();toast("فایل TSV ذخیره شد.");});
    }

    private void toast(String value){Toast.makeText(this,value,Toast.LENGTH_LONG).show();}
    private void dialog(String title,String detail,String positive,Runnable next) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(detail).setNegativeButton("بازگشت",null)
                .setPositiveButton(positive,(d,w)->next.run()).show();
    }
    private void status(String message){
        runOnUiThread(()->{if(busy && taskStatus!=null)taskStatus.setText(message);});
    }
    private interface Operation<T>{T run()throws Exception;}
    private <T> void work(String name,Operation<T> action,Consumer<T> done) {
        if(busy)return;
        busy=true; stopped.set(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        shell("working",name,"می‌توانی پردازش را متوقف کنی.",false);
        var box=panel();
        taskStatus=label(name,16,INK,false);add(box,taskStatus,12);
        ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);add(box,progress,13);
        add(box,button("توقف",false,()->{stopped.set(true);taskStatus.setText("در حال توقف…");}),0);
        worker.execute(()->{
            try {
                T result=action.run();
                runOnUiThread(()->{if(isDestroyed())return;clearTask();done.accept(result);});
            } catch (Exception | UnsatisfiedLinkError failure) {
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    boolean cancelled=stopped.get()||failure instanceof CancellationException;
                    clearTask();showHome();
                    if(cancelled)toast("پردازش متوقف شد.");
                    else new AlertDialog.Builder(this).setTitle("پردازش کامل نشد")
                            .setMessage(failure instanceof IOException && failure.getMessage()!=null
                                    ?failure.getMessage():"فایل، اتصال یا مدل را بررسی کن و دوباره امتحان کن.")
                            .setPositiveButton("بستن",null).show();
                });
            }
        });
    }
    private void clearTask(){
        busy=false;taskStatus=null;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
