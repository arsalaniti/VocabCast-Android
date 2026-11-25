package dev.vocabcast.mobile;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import java.util.concurrent.TimeUnit;

final class PersianTranslator {
    private static Translator client() {
        return Translation.getClient(new TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.ENGLISH)
                .setTargetLanguage(TranslateLanguage.PERSIAN).build());
    }
    static void download() throws Exception {
        try (Translator translator = client()) {
            Tasks.await(translator.downloadModelIfNeeded(new DownloadConditions.Builder().build()),4,TimeUnit.MINUTES);
        }
    }

    static CardStore.Fields suggest(CardStore.Fields f) throws Exception {
        try (Translator translator = client()) {
            String meaning = f.persian();
            if (meaning.trim().isEmpty()) meaning = translate(translator,f.word());
            String sentence = f.translation();
            if (sentence.trim().isEmpty()) sentence = translate(translator,f.sentence());
            String example = f.exampleFa();
            if (example.trim().isEmpty()) example = translate(translator,f.example());
            return f.edited(meaning,sentence,example);
        }
    }
    private static String translate(Translator translator,String text) throws Exception {
        if (text.trim().isEmpty()) return "";
        return Tasks.await(translator.translate(text),20, TimeUnit.SECONDS);
    }
}
