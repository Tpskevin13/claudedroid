package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.termux.R;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

/** v3.7: the app in three languages. No text is missing in any, and each phone gets its own. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidLocaleTest {

    private static final Pattern MARK = Pattern.compile("%(\\d+\\$)?[ds]|%%");

    private final Context mContext = RuntimeEnvironment.getApplication();
    private final Locale mPhone = Locale.getDefault();

    @After
    public void tearDown() {
        Locale.setDefault(mPhone);
    }

    /** Every text to translate: its name, with the marks it fills in (%1$s) in order. */
    private static Map<String, String> texts(String folder) throws Exception {
        Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(new File("src/main/res/" + folder + "/claudedroid_strings.xml")).getDocumentElement();
        Map<String, String> texts = new TreeMap<>();
        for (String tag : new String[]{"string", "plurals", "string-array"}) {
            NodeList nodes = root.getElementsByTagName(tag);
            for (int i = 0; i < nodes.getLength(); i++) {
                Element node = (Element) nodes.item(i);
                String name = node.getAttribute("name");
                if ("false".equals(node.getAttribute("translatable"))) continue;
                NodeList items = node.getElementsByTagName("item");
                // Of a plural, the last form: every language has "other".
                String text = tag.equals("plurals") ? items.item(items.getLength() - 1).getTextContent() : node.getTextContent();
                assertFalse(folder + ": empty " + name, text.trim().isEmpty());
                assertFalse(folder + ": twice " + name, texts.containsKey(name));
                texts.put(name, tag.equals("string-array") ? "" : marks(text));
            }
        }
        return texts;
    }

    private static String marks(String text) {
        List<String> marks = new ArrayList<>();
        for (Matcher matcher = MARK.matcher(text); matcher.find(); ) marks.add(matcher.group());
        Collections.sort(marks);
        return marks.toString();
    }

    @Test
    public void everyTextIsInEveryLanguage() throws Exception {
        Map<String, String> english = texts("values");
        assertTrue(english.size() > 1000);
        for (String language : ClaudedroidLocale.ALL) {
            if (language.equals("en")) continue;
            Map<String, String> translated = texts("values-" + language);
            assertEquals("names in " + language, english.keySet(), translated.keySet());
            for (String name : english.keySet())
                assertEquals(name + " in " + language, english.get(name), translated.get(name));
        }
    }

    @Test
    public void theWebPageHasTheSameTextsInEveryLanguage() throws Exception {
        String page = new String(Files.readAllBytes(new File("src/main/assets/claudedroid_web.html").toPath()), StandardCharsets.UTF_8);
        int start = page.indexOf("var T = {"), end = page.indexOf("}[lang];");
        // Without the texts, what is left are the names: es: { send: "", modes: { "": "" } }
        String names = page.substring(start, end).replaceAll("\"(\\\\.|[^\"\\\\])*\"", "\"\"");
        Map<String, Set<String>> languages = new TreeMap<>();
        Matcher language = Pattern.compile("\\b([a-z]{2}): \\{((?:[^{}]|\\{[^{}]*\\})*)\\}").matcher(names);
        while (language.find()) {
            Set<String> keys = new TreeSet<>();
            for (Matcher key = Pattern.compile("(\\w+):").matcher(language.group(2)); key.find(); ) keys.add(key.group(1));
            languages.put(language.group(1), keys);
        }
        assertEquals(new TreeSet<>(java.util.Arrays.asList(ClaudedroidLocale.ALL)), languages.keySet());
        assertTrue(languages.get("en").size() > 60);
        for (String code : ClaudedroidLocale.ALL) assertEquals(code, languages.get("en"), languages.get(code));
    }

    @Test
    public void theChosenLanguageIsTheOneOfTheTexts() {
        Set<String> seen = new HashSet<>();
        for (String language : ClaudedroidLocale.ALL) {
            ClaudedroidLocale.set(mContext, language);
            assertEquals(language, ClaudedroidLocale.current(mContext));
            assertTrue(seen.add(ClaudedroidLocale.nameOf(language)));
            assertTrue(seen.add(ClaudedroidLocale.getString(mContext, R.string.claudedroid_settings_title)));
            // The recognizer and the voice are asked for the same language.
            assertEquals(language, ClaudedroidLocale.voice(mContext).getLanguage());
        }
        assertEquals("设置", ClaudedroidLocale.getString(mContext, R.string.claudedroid_settings_title));
        assertEquals("3 个对话", ClaudedroidLocale.wrap(mContext).getResources().getQuantityString(R.plurals.claudedroid_count_chats, 3, 3));
    }

    /** Without a choice: the phone's language, or English. */
    @Test
    public void followsThePhone() {
        String[][] phones = {{"en-rUS", "en"}, {"es-rAR", "es"}, {"zh-rCN", "zh"}, {"b+zh+Hans+SG", "zh"}, {"b+zh+Hant+TW", "en"}, {"pt-rBR", "pt"}, {"pt-rPT", "pt"}, {"fr-rFR", "en"}};
        for (String[] phone : phones) {
            RuntimeEnvironment.setQualifiers(phone[0]);
            assertEquals(phone[0], phone[1], ClaudedroidLocale.current(RuntimeEnvironment.getApplication()));
        }
    }

    @Test
    public void theVoiceKeepsThePhonesCountry() {
        Locale.setDefault(new Locale("es", "AR"));
        ClaudedroidLocale.set(mContext, "es");
        assertEquals("es-AR", ClaudedroidLocale.voice(mContext).toLanguageTag());
        ClaudedroidLocale.set(mContext, "zh");
        assertEquals("zh-CN", ClaudedroidLocale.voice(mContext).toLanguageTag());
        ClaudedroidLocale.set(mContext, "pt");
        assertEquals("pt-BR", ClaudedroidLocale.voice(mContext).toLanguageTag());
        ClaudedroidLocale.set(mContext, "en");
        assertEquals("en-US", ClaudedroidLocale.voice(mContext).toLanguageTag());
    }
}
