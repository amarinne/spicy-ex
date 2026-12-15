package com.eza.spicyex.ui;

import com.eza.spicyex.Settings;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;

public class SettingsUiStringsContractTest {
    @Test
    public void everyPanelSettingHasDefaultResourceText() throws Exception {
        Set<String> names = defaultStringNames();
        assertTrue(names.contains("settings_locale_code"));
        assertTrue(names.contains("settings_locale_name"));
        String[] fixedPanelStrings = {
                "settings_enable_transliteration",
                "settings_enable_translation",
                "settings_sync_offset_summary",
                "settings_panel_resize",
                "settings_panel_close",
                "settings_cache_details_action",
                "settings_cache_details_title",
                "settings_cache_details_songs",
                "settings_cache_details_lyrics",
                "settings_cache_details_ai",
                "settings_cache_details_close",
                "settings_action_clear_translation_cache",
                "settings_action_clear_lyrics_cache",
                "settings_action_open_github",
                "settings_status_summary",
                "settings_diagnostic_source_chosen",
                "settings_diagnostic_candidates_seen",
                "settings_diagnostic_type_chosen",
                "settings_diagnostic_cache_write",
                "settings_yes",
                "settings_no"
        };
        for (String name : fixedPanelStrings) assertTrue("Missing " + name, names.contains(name));
        String[] explicitAiModeLabels = {
                "settings_option_ai_translation_mode_on_demand",
                "settings_option_ai_translation_mode_always_use_ai",
                "settings_option_ai_translation_pipeline_google_preview",
                "settings_option_ai_translation_pipeline_ai_only",
                "settings_option_ai_translation_pipeline_google_draft",
                "settings_option_ai_pronunciation_mode_on_demand",
                "settings_option_ai_pronunciation_mode_always_use_ai",
                "settings_option_ai_pronunciation_source_layered",
                "settings_option_ai_pronunciation_source_ai_only"
        };
        for (String name : explicitAiModeLabels) {
            assertTrue("Missing " + name, names.contains(name));
        }
        Set<Settings.Section> sections = new HashSet<>();
        for (Settings.Setting<?> setting : Settings.ALL) {
            if (setting.section == Settings.INTERNAL) continue;
            sections.add(setting.section);
            assertTrue("Missing " + SettingsUiResourceNames.setting(setting),
                    names.contains(SettingsUiResourceNames.setting(setting)));
            if (setting instanceof Settings.StringSetting && setting.allowedValues != null) {
                for (Object value : setting.allowedValues) {
                    String specific = SettingsUiResourceNames.option(setting.key, String.valueOf(value));
                    String generic = SettingsUiResourceNames.option(String.valueOf(value));
                    assertTrue("Missing " + specific + " or " + generic,
                            names.contains(specific) || names.contains(generic));
                }
            }
        }
        sections.add(Settings.DEBUG);
        for (Settings.Section section : sections) {
            assertTrue("Missing " + SettingsUiResourceNames.section(section),
                    names.contains(SettingsUiResourceNames.section(section)));
        }
    }

    @Test
    public void resourceNameNormalizationIsStableForStoredValues() {
        assertTrue("settings_option_zh_tw".equals(SettingsUiResourceNames.option("zh-TW")));
        assertTrue("settings_option_left_to_right_sentence".equals(
                SettingsUiResourceNames.option("Left to right (sentence)")));
    }

    @Test
    public void contributionTemplateCoversSettingsAndDiagnosticsStrings() throws Exception {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.putAll(stringValues("src/main/res/values/strings.xml"));
        expected.putAll(stringValues("src/main/res/values/diagnostics.xml"));
        Map<String, String> actual = stringValues("translation/strings-template.xml");
        assertEquals("strings-template.xml keys must match values/{strings,diagnostics}.xml",
                expected.keySet(), actual.keySet());
        List<String> drifted = new ArrayList<>();
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            String tplValue = actual.get(entry.getKey());
            if (!entry.getValue().equals(tplValue)) {
                drifted.add(entry.getKey() + ": expected '" + entry.getValue()
                        + "' but template has '" + tplValue + "'");
            }
        }
        assertEquals("strings-template.xml value drift: " + drifted, 0, drifted.size());
    }

    private static final Pattern FORMAT_SPECIFIER =
            Pattern.compile("%(?:(\\d+)\\$)?([-+# 0,(]*\\d*(?:\\.\\d+)?[a-zA-Z%])");

    static List<String> extractFormatSpecifiers(String text) {
        List<String> specs = new ArrayList<>();
        if (text == null) return specs;
        Matcher matcher = FORMAT_SPECIFIER.matcher(text);
        while (matcher.find()) {
            if ("%".equals(matcher.group(2))) continue;
            specs.add(matcher.group(0));
        }
        Collections.sort(specs);
        return specs;
    }

    static List<String> findEmptyStringValues(String label, Map<String, String> values) {
        List<String> violations = new ArrayList<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getValue() == null || entry.getValue().trim().isEmpty()) {
                violations.add(label + ":" + entry.getKey());
            }
        }
        return violations;
    }

    static List<String> findOrphanLocaleKeys(String label, Map<String, String> base,
                                             Map<String, String> locale) {
        List<String> orphans = new ArrayList<>();
        for (String key : locale.keySet()) {
            if (!base.containsKey(key)) orphans.add(label + ":" + key);
        }
        return orphans;
    }

    static List<String> findFormatSpecifierMismatches(String label, Map<String, String> base,
                                                      Map<String, String> locale) {
        List<String> mismatches = new ArrayList<>();
        for (Map.Entry<String, String> entry : locale.entrySet()) {
            String baseValue = base.get(entry.getKey());
            if (baseValue == null) continue;
            List<String> expected = extractFormatSpecifiers(baseValue);
            List<String> actual = extractFormatSpecifiers(entry.getValue());
            if (!expected.equals(actual)) {
                mismatches.add(label + ":" + entry.getKey()
                        + " expected " + expected + " but was " + actual);
            }
        }
        return mismatches;
    }

    @Test
    public void noEmptyStringValuesExistAcrossBaseTemplateOrLocales() throws Exception {
        Map<String, String> badFixture = new HashMap<>();
        badFixture.put("empty_key", "   ");
        assertFalse("empty string fixture must fail",
                findEmptyStringValues("fixture", badFixture).isEmpty());
        Map<String, String> okFixture = new HashMap<>();
        okFixture.put("ok_key", "Ready");
        assertTrue("non-empty string fixture must pass",
                findEmptyStringValues("fixture", okFixture).isEmpty());

        List<String> violations = new ArrayList<>();
        violations.addAll(findEmptyStringValues("values/strings.xml",
                stringValues("src/main/res/values/strings.xml")));
        violations.addAll(findEmptyStringValues("values/diagnostics.xml",
                stringValues("src/main/res/values/diagnostics.xml")));
        violations.addAll(findEmptyStringValues("translation/strings-template.xml",
                stringValues("translation/strings-template.xml")));

        int localeFilesChecked = 0;
        for (File localeDir : localeResourceDirs()) {
            for (String fileName : new String[]{"strings.xml", "diagnostics.xml"}) {
                File file = new File(localeDir, fileName);
                if (!file.isFile()) continue;
                localeFilesChecked++;
                violations.addAll(findEmptyStringValues(
                        localeDir.getName() + "/" + fileName, stringValues(file)));
            }
        }
        assertTrue("expected locale XML files", localeFilesChecked > 0);
        assertEquals("empty string values: " + violations, 0, violations.size());
    }

    @Test
    public void localeFilesContainNoOrphanKeysAndMatchBaseFormatSpecifiers() throws Exception {
        Map<String, String> baseFixture = new HashMap<>();
        baseFixture.put("msg", "%1$s: %2$d%%");
        Map<String, String> badLocaleFixture = new HashMap<>();
        badLocaleFixture.put("orphan_key", "Stale");
        badLocaleFixture.put("msg", "%1$d");
        assertFalse("orphan key fixture must fail",
                findOrphanLocaleKeys("fixture", baseFixture, badLocaleFixture).isEmpty());
        assertFalse("format mismatch fixture must fail",
                findFormatSpecifierMismatches("fixture", baseFixture, badLocaleFixture).isEmpty());
        Map<String, String> okLocaleFixture = new HashMap<>();
        okLocaleFixture.put("msg", "%2$d%% (%1$s)");
        assertTrue("valid locale fixture must have no orphans",
                findOrphanLocaleKeys("fixture", baseFixture, okLocaleFixture).isEmpty());
        assertTrue("reordered matching specifiers fixture must pass",
                findFormatSpecifierMismatches("fixture", baseFixture, okLocaleFixture).isEmpty());

        Map<String, String> baseStrings = stringValues("src/main/res/values/strings.xml");
        Map<String, String> baseDiagnostics = stringValues("src/main/res/values/diagnostics.xml");
        List<String> orphans = new ArrayList<>();
        List<String> mismatches = new ArrayList<>();
        int localeFilesChecked = 0;

        for (File localeDir : localeResourceDirs()) {
            File stringsFile = new File(localeDir, "strings.xml");
            if (stringsFile.isFile()) {
                localeFilesChecked++;
                Map<String, String> localeStrings = stringValues(stringsFile);
                String label = localeDir.getName() + "/strings.xml";
                orphans.addAll(findOrphanLocaleKeys(label, baseStrings, localeStrings));
                mismatches.addAll(findFormatSpecifierMismatches(label, baseStrings, localeStrings));
            }
            File diagFile = new File(localeDir, "diagnostics.xml");
            if (diagFile.isFile()) {
                localeFilesChecked++;
                Map<String, String> localeDiag = stringValues(diagFile);
                String label = localeDir.getName() + "/diagnostics.xml";
                orphans.addAll(findOrphanLocaleKeys(label, baseDiagnostics, localeDiag));
                mismatches.addAll(findFormatSpecifierMismatches(label, baseDiagnostics, localeDiag));
            }
        }
        assertTrue("expected locale XML files", localeFilesChecked > 0);
        assertEquals("orphan locale keys: " + orphans, 0, orphans.size());
        assertEquals("format specifier mismatches: " + mismatches, 0, mismatches.size());
    }

    @Test
    public void zhLocaleCoversEveryAiStringSoTheAiPanelNeverFallsBackToEnglish() throws Exception {
        Set<String> names = stringNames("src/main/res/values-zh-rCN/strings.xml");
        int covered = 0;
        for (String name : defaultStringNames()) {
            if (!isAiPanelString(name)) continue;
            assertTrue("zh-RN locale is missing " + name, names.contains(name));
            covered++;
        }
        assertTrue("the AI string family was expected to be non-empty", covered > 100);
    }

    @Test
    public void zhLocaleCoversEveryDiagnosticString() throws Exception {
        Set<String> expected = stringNames("src/main/res/values/diagnostics.xml");
        Set<String> actual = stringNames("src/main/res/values-zh-rCN/diagnostics.xml");
        List<String> missing = new ArrayList<>();
        for (String name : expected) {
            if (!actual.contains(name)) missing.add(name);
        }
        assertTrue("values-zh-rCN/diagnostics.xml is missing: " + missing, missing.isEmpty());
    }

    private static final Map<String, String> VERBATIM_ENGLISH_STRINGS = new LinkedHashMap<>();
    static {
        // Interface language stays English in every locale so users can always find it.
        VERBATIM_ENGLISH_STRINGS.put("settings_label_settings_ui_language", "Interface language");
        // Brand-only source/app names never translate.
        VERBATIM_ENGLISH_STRINGS.put("app_name", "Spicy EX");
        VERBATIM_ENGLISH_STRINGS.put("settings_option_apple_music", "Apple Music");
        VERBATIM_ENGLISH_STRINGS.put("settings_option_spicy", "Spicy");
        VERBATIM_ENGLISH_STRINGS.put("settings_option_lrclib", "LRCLIB");
        VERBATIM_ENGLISH_STRINGS.put("settings_option_spotify", "Spotify");
    }

    static List<String> findVerbatimStringViolations(String label, Map<String, String> values) {
        List<String> violations = new ArrayList<>();
        for (Map.Entry<String, String> rule : VERBATIM_ENGLISH_STRINGS.entrySet()) {
            String actual = values.get(rule.getKey());
            if (actual != null && !rule.getValue().equals(actual)) {
                violations.add(label + ":" + rule.getKey() + " expected '" + rule.getValue()
                        + "' but was '" + actual + "'");
            }
        }
        return violations;
    }

    @Test
    public void interfaceLanguageAndBrandNamesStayEnglishAcrossEveryLocale() throws Exception {
        Map<String, String> badFixture = new HashMap<>();
        badFixture.put("settings_label_settings_ui_language", "界面语言");
        assertFalse("translated interface language fixture must fail",
                findVerbatimStringViolations("fixture", badFixture).isEmpty());
        Map<String, String> okFixture = new HashMap<>();
        okFixture.put("settings_label_settings_ui_language", "Interface language");
        okFixture.put("settings_option_spotify", "Spotify");
        assertTrue("verbatim English fixture must pass",
                findVerbatimStringViolations("fixture", okFixture).isEmpty());

        List<String> violations = new ArrayList<>();
        violations.addAll(findVerbatimStringViolations("values/strings.xml",
                stringValues("src/main/res/values/strings.xml")));
        violations.addAll(findVerbatimStringViolations("translation/strings-template.xml",
                stringValues("translation/strings-template.xml")));

        int localesChecked = 0;
        for (File child : localeResourceDirs()) {
            File stringsFile = new File(child, "strings.xml");
            if (!stringsFile.isFile()) continue;
            localesChecked++;
            violations.addAll(findVerbatimStringViolations(
                    child.getName() + "/strings.xml",
                    stringValues(stringsFile)));
        }
        assertTrue("expected at least one locale strings.xml", localesChecked > 0);
        assertEquals("verbatim English string violations: " + violations, 0, violations.size());
    }

    private static List<File> localeResourceDirs() {
        File resDir = new File("src/main/res");
        if (!resDir.isDirectory()) resDir = new File("app/src/main/res");
        assertTrue("res directory not found", resDir.isDirectory());
        File[] children = resDir.listFiles();
        assertTrue("res directory empty", children != null && children.length > 0);
        List<File> dirs = new ArrayList<>();
        for (File child : children) {
            if (child.isDirectory() && child.getName().startsWith("values-")) {
                dirs.add(child);
            }
        }
        return dirs;
    }

    private static Map<String, String> stringValues(String path) throws Exception {
        File file = new File(path);
        if (!file.isFile()) file = new File("app/" + path);
        return stringValues(file);
    }

    private static Map<String, String> stringValues(File file) throws Exception {
        assertTrue("strings XML not found: " + file.getPath(), file.isFile());
        NodeList strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                .getElementsByTagName("string");
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < strings.getLength(); i++) {
            Element element = (Element) strings.item(i);
            values.put(element.getAttribute("name"), element.getTextContent());
        }
        return values;
    }

    /**
     * Every string the AI panel can render, by the four prefixes it actually uses.
     *
     * <p>The first version of this check covered {@code settings_ai_} and {@code lyrics_ai_} only,
     * and reported the family complete while {@code Provider}, {@code Custom (OpenAI-compatible)},
     * and the trigger labels still rendered in English on a zh device — they live under
     * {@code settings_label_ai_} and {@code settings_option_ai_}. A filter that names the family
     * narrower than the panel does is a filter that passes on a screen full of English.
     */
    private static boolean isAiPanelString(String name) {
        return name.startsWith("settings_ai_")
                || name.startsWith("lyrics_ai_")
                || name.startsWith("settings_label_ai_")
                || name.startsWith("settings_option_ai_")
                || "settings_section_ai".equals(name);
    }

    private static Set<String> defaultStringNames() throws Exception {
        return stringNames("src/main/res/values/strings.xml");
    }

    private static Set<String> stringNames(String path) throws Exception {
        File file = new File(path);
        if (!file.isFile()) file = new File("app/" + path);
        assertTrue("Default strings.xml not found from " + new File(".").getAbsolutePath(), file.isFile());
        NodeList strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                .getElementsByTagName("string");
        Set<String> names = new HashSet<>();
        for (int i = 0; i < strings.getLength(); i++) {
            Element element = (Element) strings.item(i);
            names.add(element.getAttribute("name"));
        }
        return names;
    }
}
