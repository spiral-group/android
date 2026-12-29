#!/usr/bin/env python3
#
# Copyright 2026 the Spiral authors.
#
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Run: python3 tools/spiral/strings/test_ios_to_android.py"""

import json
import pathlib
import unittest
import xml.etree.ElementTree as ET

import ios_to_android as converter
from ios_to_android import ConversionError, Upstream, android_text, convert, convert_format, parse_strings, plural_resources


def plural(fmt="%#@COUNT@", **variables):
    entry = {"NSStringLocalizedFormatKey": fmt}
    for name, rules in variables.items():
        entry[name] = {"NSStringFormatSpecTypeKey": "NSStringPluralRuleType", "NSStringFormatValueTypeKey": "d", **rules}
    return entry


def locale(strings=None, plurals=None, upstream_strings=None, upstream_plurals=None):
    return {"spiral": (strings or {}, plurals or {}), "upstream": (upstream_strings or {}, upstream_plurals or {})}


def upstream(**directories):
    return Upstream({name.replace("_", "-"): own for name, own in directories.items()})


def strings_of(out, directory="values"):
    return parse_xml(out.files[converter.STRINGS_RES / directory / "spiral.xml"])


def overrides_of(out, directory="values"):
    return parse_xml(out.files[converter.OVERRIDES_RES / directory / "spiral_overrides.xml"])


def parse_xml(text):
    result = {}
    for element in ET.fromstring(text.encode()):
        if element.tag == "string":
            result[element.attrib["name"]] = element.text
        else:
            result[element.attrib["name"]] = {item.attrib["quantity"]: item.text for item in element}
    return result


class ParseStrings(unittest.TestCase):
    def test_reads_pairs_between_comments(self):
        text = '/* a "comment" = "x"; */\n// "b" = "c";\n"key_one" = "One";\n\n"key_two"="Two" ;'
        self.assertEqual(parse_strings(text), {"key_one": "One", "key_two": "Two"})

    def test_unescapes(self):
        self.assertEqual(parse_strings(r'"k" = "a \"b\"\nc\\d\U00e9";'), {"k": 'a "b"\nc\\dé'})

    def test_keeps_a_url_in_a_value(self):
        self.assertEqual(parse_strings('"k" = "https://spiral.md";'), {"k": "https://spiral.md"})

    def test_refuses_a_missing_semicolon(self):
        with self.assertRaisesRegex(ConversionError, "line 2"):
            parse_strings('"a" = "b";\n"k" = "v"\n"l" = "w";')

    def test_refuses_a_repeated_key(self):
        with self.assertRaisesRegex(ConversionError, "twice"):
            parse_strings('"k" = "a"; "k" = "b";')

    def test_refuses_an_unknown_escape(self):
        with self.assertRaises(ConversionError):
            parse_strings(r'"k" = "\q";')


class ConvertFormat(unittest.TestCase):
    def test_objects_become_strings(self):
        self.assertEqual(convert_format("%1$@ and %2$d"), ("%1$s and %2$d", {1: "s", 2: "d"}))

    def test_keeps_the_numbers_of_reordered_arguments(self):
        self.assertEqual(convert_format("%2$@ by %1$@"), ("%2$s by %1$s", {2: "s", 1: "s"}))

    def test_numbers_the_unnumbered(self):
        self.assertEqual(convert_format("%@ has %d"), ("%1$s has %2$d", {1: "s", 2: "d"}))

    def test_drops_the_length(self):
        self.assertEqual(convert_format("%ld %lld %lu")[0], "%1$d %2$d %3$d")

    def test_keeps_the_precision(self):
        self.assertEqual(convert_format("%.1f")[0], "%1$.1f")
        self.assertEqual(convert_format("%2$02d:%1$02d")[0], "%2$02d:%1$02d")

    def test_a_percent_stays_doubled_beside_an_argument(self):
        self.assertEqual(convert_format("%1$d%% left")[0], "%1$d%% left")

    def test_a_percent_is_single_without_arguments(self):
        # getString(id) doesn't format, so %% would show as it is.
        self.assertEqual(convert_format("50%% off"), ("50% off", {}))

    def test_the_same_argument_twice(self):
        self.assertEqual(convert_format("%1$@, %1$@")[1], {1: "s"})

    def test_refuses(self):
        for text in ("100%", "100% (all)", "100 % der Zeit", "50% de plus", "%1$d von 100 % der Zeit", "%1$@ %@", "%1$@ %1$d", "%c", "% %"):
            with self.subTest(text), self.assertRaises(ConversionError):
                convert_format(text)


class Plurals(unittest.TestCase):
    def test_one_variable(self):
        plurals, strings, arguments = plural_resources("k", plural(COUNT={"one": "%1$d chat", "other": "%1$d chats"}))
        self.assertEqual(plurals, {"k": {"one": "%1$d chat", "other": "%1$d chats"}})
        self.assertEqual((strings, arguments), ({}, {"k": {1: "d"}}))

    def test_the_text_round_the_variable_joins_every_category(self):
        plurals, _, arguments = plural_resources("k", plural("%1$@: %#@N@!", N={"one": "%2$d vote", "other": "%2$d votes"}))
        self.assertEqual(plurals["k"], {"one": "%1$s: %2$d vote!", "other": "%1$s: %2$d votes!"})
        self.assertEqual(arguments["k"], {1: "s", 2: "d"})

    def test_all_six_categories_in_order(self):
        rules = {category: f"{category} %1$d" for category in reversed(converter.CATEGORIES)}
        plurals, _, _ = plural_resources("k", plural(COUNT=rules))
        self.assertEqual(tuple(plurals["k"]), converter.CATEGORIES)

    def test_a_category_may_leave_its_number_out(self):
        plurals, _, _ = plural_resources("k", plural(COUNT={"one": "a chat", "other": "%1$d chats"}))
        self.assertEqual(plurals["k"]["one"], "a chat")

    def test_a_category_may_not_add_an_argument(self):
        with self.assertRaises(ConversionError):
            plural_resources("k", plural(COUNT={"one": "%1$d of %2$@", "other": "%1$d chats"}))

    def test_two_variables_become_two_plurals_and_a_join(self):
        entry = plural(
            "%#@SENT@, %#@FAILED@",
            SENT={"one": "Shared to %1$d chat", "other": "Shared to %1$d chats"},
            FAILED={"other": "%2$d couldn't be shared"},
        )
        plurals, strings, arguments = plural_resources("k", entry)
        self.assertEqual(plurals["k_sent"]["other"], "Shared to %1$d chats")
        self.assertEqual(plurals["k_failed"]["other"], "%1$d couldn't be shared")
        self.assertEqual(strings, {"k": "%1$s, %2$s"})
        self.assertEqual(arguments, {"k": {1: "s", 2: "s"}, "k_sent": {1: "d"}, "k_failed": {1: "d"}})

    def test_refuses_no_other(self):
        with self.assertRaisesRegex(ConversionError, "other"):
            plural_resources("k", plural(COUNT={"one": "x"}))

    def test_refuses_an_unknown_category(self):
        with self.assertRaisesRegex(ConversionError, "lots"):
            plural_resources("k", plural(COUNT={"other": "x", "lots": "y"}))


class AndroidText(unittest.TestCase):
    def test_escapes(self):
        self.assertEqual(android_text("Can't"), '"Can\\\'t"')
        self.assertEqual(android_text('say "hi"'), '"say \\"hi\\""')
        self.assertEqual(android_text("a\nb\\c"), '"a\\nb\\\\c"')
        self.assertEqual(android_text("Bean & Leaf <b>"), '"Bean &amp; Leaf &lt;b&gt;"')

    def test_a_leading_reference_character(self):
        self.assertEqual(android_text("@handle"), '"\\@handle"')
        self.assertEqual(android_text("?"), '"\\?"')

    def test_keeps_whitespace_by_quoting(self):
        self.assertEqual(android_text(" a  b "), '" a  b "')

    def test_three_dots_are_an_ellipsis(self):
        self.assertEqual(android_text("typing..."), '"typing…"')

    def test_round_trip(self):
        for text in ("Can't", 'a "b"\n\\c', "@me", " x "):
            self.assertEqual(converter.from_android_text(android_text(text)), text)


class Locales(unittest.TestCase):
    def test_directories(self):
        expected = {
            "en": "values",
            "uk": "values-uk",
            "en-US": "values-en-rUS",
            "id": "values-in",
            "pt-BR": "values-pt-rBR",
            "zh-Hans": "values-zh",
            "zh-Hant-TW": "values-zh-rTW",
        }
        for ios, android in expected.items():
            self.assertEqual(converter.values_directory(ios), android)


class Convert(unittest.TestCase):
    def test_own_keys(self):
        ios = {"en": locale({"a11y_hello": "Hi %@"}), "uk": locale({"a11y_hello": "Привіт, %1$@"})}
        out = convert(ios, upstream(values={}), {})
        self.assertEqual(strings_of(out), {"a11y_hello": '"Hi %1$s"'})
        self.assertEqual(strings_of(out, "values-uk"), {"a11y_hello": '"Привіт, %1$s"'})
        self.assertEqual(set(out.files), {converter.STRINGS_RES / d / "spiral.xml" for d in ("values", "values-uk")})

    def test_the_fixtures_stay_out(self):
        out = convert({"en": locale({"untranslated": "x", "k": "y"})}, upstream(values={}), {})
        self.assertEqual(strings_of(out), {"k": '"y"'})

    def test_a_clash_gets_the_prefix_in_every_locale(self):
        ios = {"en": locale({"common_ai": "AI"}), "uk": locale({"common_ai": "ШІ"})}
        out = convert(ios, upstream(values={"common_ai": ("string", '"Something else"')}), {})
        self.assertEqual(strings_of(out), {"spiral_common_ai": '"AI"'})
        self.assertEqual(strings_of(out, "values-uk"), {"spiral_common_ai": '"ШІ"'})
        self.assertIn("common_ai", out.notes[0])

    def test_a_value_for_an_upstream_key_is_an_override_of_the_app(self):
        ios = {"en": locale(upstream_strings={"tab": "Messages"}), "uk": locale({"tab": "Повідомлення"})}
        out = convert(ios, upstream(values={"tab": ("string", '"Messages"')}), {})
        self.assertEqual(overrides_of(out, "values-uk"), {"tab": '"Повідомлення"'})
        self.assertEqual(strings_of(out, "values-uk"), {})

    def test_an_upstream_key_only_ios_has_is_dropped(self):
        ios = {"en": locale(upstream_strings={"sound_ios": "Bell"}), "ru": locale({"sound_ios": "Колокольчик"})}
        out = convert(ios, upstream(values={}), {})
        self.assertNotIn(converter.OVERRIDES_RES / "values-ru" / "spiral_overrides.xml", out.files)
        self.assertIn("sound_ios", out.notes[0])

    def test_an_override_with_other_arguments_is_refused(self):
        ios = {"en": locale(upstream_strings={"k": "x"}), "uk": locale({"k": "%1$@"})}
        with self.assertRaisesRegex(ConversionError, "arguments"):
            convert(ios, upstream(values={"k": ("string", '"x"')}), {})

    def test_a_translation_with_other_arguments_is_refused(self):
        ios = {"en": locale({"k": "%1$@"}), "uk": locale({"k": "%1$d"})}
        with self.assertRaisesRegex(ConversionError, "uk: k"):
            convert(ios, upstream(values={}), {})

    def test_a_translation_without_a_base_is_refused(self):
        with self.assertRaisesRegex(ConversionError, "not in en"):
            convert({"en": locale(), "uk": locale({"k": "x"})}, upstream(values={}), {})

    def test_a_key_that_is_no_resource_name_is_refused(self):
        with self.assertRaisesRegex(ConversionError, "resource name"):
            convert({"en": locale({"a.b": "x"})}, upstream(values={}), {})

    def test_plurals_are_written(self):
        ios = {"en": locale(plurals={"k": plural(COUNT={"one": "%1$d a", "other": "%1$d b"})})}
        out = convert(ios, upstream(values={}), {})
        self.assertEqual(strings_of(out), {"k": {"one": '"%1$d a"', "other": '"%1$d b"'}})
        self.assertEqual((out.strings, out.plurals), (0, 1))

    def test_a_language_with_only_other_gets_only_other(self):
        rules = plural(COUNT={"one": "%1$d a", "other": "%1$d b"})
        out = convert({"en": locale(plurals={"k": rules}), "ja": locale(plurals={"k": rules})}, upstream(values={}), {})
        self.assertEqual(strings_of(out, "values-ja"), {"k": {"other": '"%1$d b"'}})
        self.assertEqual(set(strings_of(out)["k"]), {"one", "other"})

    TWO = {"SENT": {"other": "Shared to %1$d"}, "FAILED": {"other": "%2$d failed"}}

    def test_two_variables_in_another_order_are_refused(self):
        ios = {
            "en": locale(plurals={"k": plural("%#@SENT@, %#@FAILED@", **self.TWO)}),
            "de": locale(plurals={"k": plural("%#@FAILED@, %#@SENT@", **self.TWO)}),
        }
        with self.assertRaisesRegex(ConversionError, "de: k: variables"):
            convert(ios, upstream(values={}), {})

    def test_zero_only_where_android_picks_it(self):
        rules = plural(COUNT={"zero": "none", "other": "%1$d b"})
        base = locale(plurals={"k": plural(COUNT={"other": "%1$d b"})})
        out = convert({"en": base, "ar": locale(plurals={"k": rules})}, upstream(values={}), {})
        self.assertEqual(strings_of(out, "values-ar")["k"]["zero"], '"none"')
        for other in ("en", "de"):
            with self.subTest(other), self.assertRaisesRegex(ConversionError, f"{other}: k: a `zero`"):
                convert({"en": base, other: locale(plurals={"k": rules})}, upstream(values={}), {})


class Android(unittest.TestCase):
    IOS = {"en": locale({"route": "iPhone", "k": "x"}), "uk": locale({"route": "iPhone", "k": "y"}), "de": locale({"route": "iPhone", "k": "z"})}

    def test_androids_words_and_the_base_for_the_rest(self):
        out = convert(self.IOS, upstream(values={}), {"$android": {"route": {"en": "Phone", "uk": "Телефон"}}})
        self.assertEqual(strings_of(out), {"route": '"Phone"', "k": '"x"'})
        self.assertEqual(strings_of(out, "values-uk"), {"route": '"Телефон"', "k": '"y"'})
        self.assertEqual(strings_of(out, "values-de"), {"k": '"z"'})

    def test_the_other_languages_keep_ios_words_when_asked(self):
        words = {"en": "Phone", "uk": "Телефон", "$others": "ios"}
        out = convert(self.IOS, upstream(values={}), {"$android": {"route": words}})
        self.assertEqual(strings_of(out)["route"], '"Phone"')
        self.assertEqual(strings_of(out, "values-uk")["route"], '"Телефон"')
        self.assertEqual(strings_of(out, "values-de")["route"], '"iPhone"')
        with self.assertRaisesRegex(ConversionError, "others is"):
            convert(self.IOS, upstream(values={}), {"$android": {"route": {"en": "Phone", "$others": "en"}}})

    def test_null_drops_the_key(self):
        out = convert(self.IOS, upstream(values={}), {"$android": {"route": None}})
        self.assertEqual(strings_of(out), {"k": '"x"'})

    def test_refuses_a_key_ios_does_not_have_and_words_without_the_base(self):
        with self.assertRaisesRegex(ConversionError, "gone is no string"):
            convert(self.IOS, upstream(values={}), {"$android": {"gone": None}})
        with self.assertRaisesRegex(ConversionError, "route: no en"):
            convert(self.IOS, upstream(values={}), {"$android": {"route": {"uk": "Телефон"}}})


    def test_androids_own_strings_and_the_base_for_the_rest(self):
        own = {"ask": {"en": "Open the invitation from %1$@?", "uk": "Відкрити запрошення від %1$@?"}}
        out = convert(self.IOS, upstream(values={}), {"$android_only": own})
        self.assertEqual(strings_of(out)["ask"], '"Open the invitation from %1$s?"')
        self.assertEqual(strings_of(out, "values-uk")["ask"], '"Відкрити запрошення від %1$s?"')
        self.assertNotIn("ask", strings_of(out, "values-de"))

    def test_a_run_names_the_texts_some_languages_still_lack(self):
        everywhere = {"en": "Phone", "uk": "Телефон", "de": "Telefon"}
        android = {"route": everywhere}
        own = {"ask": {"en": "Open?", "uk": "Відкрити?"}, "ago": {"en": "1 day ago"}}
        out = convert(self.IOS, upstream(values={}), {"$android": android, "$android_only": own})
        self.assertIn("not in every language yet: ask", out.notes)
        own["ask"]["de"] = "Öffnen?"
        out = convert(self.IOS, upstream(values={}), {"$android": android, "$android_only": own})
        self.assertFalse([note for note in out.notes if "language" in note])

    def test_refuses_an_own_string_ios_has_or_without_the_base(self):
        with self.assertRaisesRegex(ConversionError, "route is a string of iOS's"):
            convert(self.IOS, upstream(values={}), {"$android_only": {"route": {"en": "x"}}})
        with self.assertRaisesRegex(ConversionError, "ask: no en"):
            convert(self.IOS, upstream(values={}), {"$android_only": {"ask": {"uk": "x"}}})


class Overrides(unittest.TestCase):
    ELEMENT = {"values": {"call": ("string", '"Element Call rings"')}, "values_uk": {"call": ("string", '"Дзвінок Element Call"')}}

    def convert(self, rule, ios=None, up=None):
        ios = ios or {"en": locale({"ring": "Ringing"}), "uk": locale({"ring": "Дзвонить"}), "en-US": locale({})}
        return convert(ios, upstream(**(up or self.ELEMENT)), {"$comment": "x", "call": rule})

    def test_from_an_ios_key_in_every_locale(self):
        out = self.convert({"ios": "ring"})
        self.assertEqual(overrides_of(out), {"call": '"Ringing"'})
        self.assertEqual(overrides_of(out, "values-uk"), {"call": '"Дзвонить"'})
        self.assertNotIn(converter.OVERRIDES_RES / "values-en-rUS" / "spiral_overrides.xml", out.files)

    def test_words_replaced_in_upstreams_own_translation(self):
        out = self.convert({"replace": {"Element Call": "Spiral"}})
        self.assertEqual(overrides_of(out), {"call": '"Spiral rings"'})
        self.assertEqual(overrides_of(out, "values-uk"), {"call": '"Дзвінок Spiral"'})

    def test_a_locales_own_words_come_first(self):
        out = self.convert({"replace": {"Element Call": "Spiral"}, "replace_in": {"uk": {"Дзвінок Element Call": "Дзвонить Spiral"}}})
        self.assertEqual(overrides_of(out, "values-uk"), {"call": '"Дзвонить Spiral"'})
        self.assertEqual(overrides_of(out), {"call": '"Spiral rings"'})

    def test_a_locales_word_that_is_also_everyones(self):
        out = self.convert({"replace": {"Element Call": "Spiral"}, "replace_in": {"uk": {"Element Call": "Спіралі"}}})
        self.assertEqual(overrides_of(out, "values-uk"), {"call": '"Дзвінок Спіралі"'})
        self.assertEqual(overrides_of(out), {"call": '"Spiral rings"'})

    def test_everyones_words_apply_to_what_a_locales_own_left(self):
        rule = {"replace": {"Riot": "Spiral", "Element Call": "Spiral"}, "replace_in": {"uk": {"Дзвінок Element": "Виклик Riot"}}}
        self.assertEqual(overrides_of(self.convert(rule), "values-uk"), {"call": '"Виклик Spiral Call"'})

    def test_a_locales_word_that_is_not_there_is_refused(self):
        with self.assertRaisesRegex(ConversionError, "uk: .*replace_in: no 'Riot'"):
            self.convert({"replace": {"Element Call": "Spiral"}, "replace_in": {"uk": {"Riot": "Spiral"}}})
        with self.assertRaisesRegex(ConversionError, "en-US: .*replace_in: no 'Element'"):
            self.convert({"replace": {"Element Call": "Spiral"}, "replace_in": {"en-US": {"Element": "Spiral"}}})
        with self.assertRaisesRegex(ConversionError, r"replace_in: no locale \['xx'\]"):
            self.convert({"replace": {"Element Call": "Spiral"}, "replace_in": {"xx": {"Element": "Spiral"}}})

    def test_a_locales_words_alone_mend_that_locale_only(self):
        out = self.convert({"replace_in": {"uk": {"Дзвінок": "Виклик"}}})
        self.assertEqual(overrides_of(out, "values-uk"), {"call": '"Виклик Element Call"'})
        self.assertNotIn(converter.OVERRIDES_RES / "values" / "spiral_overrides.xml", out.files)
        with self.assertRaisesRegex(ConversionError, "uk: .*replace_in: no 'Riot'"):
            self.convert({"replace_in": {"uk": {"Riot": "Spiral"}}})

    def test_nothing_to_replace_is_refused(self):
        with self.assertRaisesRegex(ConversionError, "nothing to replace"):
            self.convert({"replace": {"Riot": "Spiral"}})

    def test_one_text(self):
        out = self.convert({"text": "Spiral", "translatable": False})
        self.assertIn('<string name="call" translatable="false">"Spiral"</string>', out.files[converter.OVERRIDES_RES / "values" / "spiral_overrides.xml"])
        self.assertNotIn(converter.OVERRIDES_RES / "values-uk" / "spiral_overrides.xml", out.files)

    def test_an_unknown_upstream_key_is_refused(self):
        with self.assertRaisesRegex(ConversionError, "no string of upstream"):
            self.convert({"text": "x"}, up={"values": {}})

    def test_arguments_must_match_unless_dropped(self):
        up = {"values": {"call": ("string", '"Welcome to %1$s"')}}
        ios = {"en": locale({"ring": "Ringing"})}
        with self.assertRaisesRegex(ConversionError, "arguments"):
            self.convert({"ios": "ring"}, ios, up)
        out = self.convert({"ios": "ring", "drops_arguments": True}, ios, up)
        self.assertEqual(overrides_of(out), {"call": '"Ringing"'})


class Twins(unittest.TestCase):
    """A Spiral key `X_spiral` whose stem `X` is one of Element's strings is also Spiral's words for `X`."""

    ELEMENT = {"values": {"enter": ("string", '"Enter your recovery key"')}, "values_uk": {"enter": ("string", '"Введіть ключ"')}}
    IOS = {"en": locale({"enter_spiral": "Unlock your messages"}), "uk": locale({"enter_spiral": "Розблокуйте повідомлення"}), "en-US": locale({})}

    def test_a_twin_becomes_an_override_in_every_locale(self):
        out = convert(self.IOS, upstream(**self.ELEMENT), {})
        self.assertEqual(overrides_of(out), {"enter": '"Unlock your messages"'})
        self.assertEqual(overrides_of(out, "values-uk"), {"enter": '"Розблокуйте повідомлення"'})
        self.assertNotIn(converter.OVERRIDES_RES / "values-en-rUS" / "spiral_overrides.xml", out.files)
        self.assertEqual(strings_of(out), {"enter_spiral": '"Unlock your messages"'})

    def test_an_explicit_entry_wins_over_the_twin(self):
        ios = {"en": locale({"enter_spiral": "Unlock", "other": "Other"}), "uk": locale({"enter_spiral": "Розблокуйте", "other": "Інше"})}
        out = convert(ios, upstream(**self.ELEMENT), {"enter": {"ios": "other"}})
        self.assertEqual(overrides_of(out), {"enter": '"Other"'})
        self.assertEqual(overrides_of(out, "values-uk"), {"enter": '"Інше"'})

    def test_the_twin_wins_over_ioss_own_words_for_the_stem(self):
        ios = {"en": locale({"enter_spiral": "Unlock"}, upstream_strings={"enter": "Enter"}), "uk": locale({"enter": "Старе", "enter_spiral": "Нове"})}
        out = convert(ios, upstream(**self.ELEMENT), {})
        self.assertEqual(overrides_of(out, "values-uk"), {"enter": '"Нове"'})

    def test_a_twin_whose_placeholders_differ_is_refused(self):
        up = {"values": {"enter": ("string", '"Enter the key of %1$s"')}}
        with self.assertRaisesRegex(ConversionError, "en: enter_spiral: arguments"):
            convert(self.IOS, upstream(**up), {})

    def test_a_locale_without_the_twin_is_refused(self):
        ios = {**self.IOS, "de": locale({"x": "y"})}
        ios["en"] = locale({"enter_spiral": "Unlock", "x": "y"})
        with self.assertRaisesRegex(ConversionError, "de: enter_spiral: no words for Element's enter"):
            convert(ios, upstream(**self.ELEMENT), {})

    def test_a_twin_with_androids_words_writes_them(self):
        out = convert(self.IOS, upstream(**self.ELEMENT), {"$android": {"enter_spiral": {"en": "Unlock on this phone", "uk": "Розблокуйте на телефоні"}}})
        self.assertEqual(overrides_of(out), {"enter": '"Unlock on this phone"'})
        self.assertEqual(overrides_of(out, "values-uk"), {"enter": '"Розблокуйте на телефоні"'})

    def test_a_twin_of_an_element_plural_is_refused(self):
        up = {"values": {"enter": ("plurals", {"other": '"%d keys"'})}}
        with self.assertRaisesRegex(ConversionError, "enter_spiral: Element's enter is a plurals"):
            convert(self.IOS, upstream(**up), {})


class Copies(unittest.TestCase):
    UP = {
        "values": {"new": ("plurals", {"one": '"%d new"', "other": '"%d news"'}), "err": ("string", '"Can\\\'t"')},
        "values_uk": {"err": ("string", '"Не вийшло"')},
    }

    def test_a_string_and_a_plural_under_spirals_prefix(self):
        ios = {"en": locale({"k": "x"}), "uk": locale({"k": "y"})}
        out = convert(ios, upstream(**self.UP), {"$copies": ["new", "err"]})
        self.assertEqual(
            strings_of(out),
            {"k": '"x"', "spiral_err": '"Can\\\'t"', "spiral_new": {"one": '"%d new"', "other": '"%d news"'}},
        )
        self.assertEqual(strings_of(out, "values-uk"), {"k": '"y"', "spiral_err": '"Не вийшло"'})

    def test_a_copy_takes_ios_words_for_the_same_key_where_a_locale_has_them(self):
        ios = {"en": locale({"k": "x"}, upstream_strings={"err": "Can't"}), "uk": locale({"k": "y", "err": "Наше"})}
        out = convert(ios, upstream(**self.UP), {"$copies": ["err"]})
        self.assertEqual(strings_of(out)["spiral_err"], '"Can\\\'t"')
        self.assertEqual(strings_of(out, "values-uk")["spiral_err"], '"Наше"')

    def test_one_upstream_deleted_is_copied_from_the_release_that_had_it(self):
        current = upstream(values={"err": ("string", '"Can\\\'t"')})
        current.retired["new"] = upstream(**self.UP)
        out = convert({"en": locale(), "uk": locale()}, current, {"$copies": ["new"]})
        self.assertEqual(strings_of(out), {"spiral_new": {"one": '"%d new"', "other": '"%d news"'}})

    def test_a_translation_upstream_dropped_comes_back_until_upstream_has_it_again(self):
        old = {"chats": ("string", '"Chats"'), "moved": ("string", '"Old"'), "gone": ("string", '"Gone"'), "kept": ("string", '"Kept"')}
        now = {"chats": ("string", '"Chats"'), "moved": ("string", '"New"'), "kept": ("string", '"Kept"')}
        words = {"chats": ("string", '"Бесіди"'), "moved": ("string", '"Старе"'), "gone": ("string", '"Нема"'), "kept": ("string", '"Було"')}
        current = upstream(values=now, **{"values-uk": {"kept": ("string", '"Є"')}})
        current.before = upstream(values=old, **{"values-uk": words})
        ios = {"en": locale({"k": "x"}), "uk": locale({"k": "y"})}
        self.assertEqual(overrides_of(convert(ios, current, {}), "values-uk"), {"chats": '"Бесіди"'})
        current.resources["values-uk"]["chats"] = ("string", '"Чати"')
        self.assertNotIn(converter.OVERRIDES_RES / "values-uk" / "spiral_overrides.xml", convert(ios, current, {}).files)

    def test_a_lost_translation_with_a_rule_of_ours_stays_away(self):
        current = upstream(values={"open": ("string", '"Open Element"')})
        current.before = upstream(values={"open": ("string", '"Open Element"')}, **{"values-uk": {"open": ("string", '"Відкрити Element"')}})
        ios = {"en": locale({"k": "x"}), "uk": locale({"k": "y"})}
        for rule in ({"replace": {"Element": "Spiral"}}, {"text": "Open Spiral"}):
            out = convert(ios, current, {"open": rule})
            self.assertEqual(overrides_of(out, "values"), {"open": '"Open Spiral"'})
            self.assertNotIn(converter.OVERRIDES_RES / "values-uk" / "spiral_overrides.xml", out.files)

    def test_a_release_is_read_from_git(self):
        own = Upstream.read_revision(pathlib.Path(converter.ROOT), "v26.10.1")
        self.assertEqual(own.tag("notification_new_messages_for_room"), "plurals")
        self.assertIsNone(Upstream.read(pathlib.Path(converter.ROOT)).tag("notification_new_messages_for_room"))

    def test_one_upstream_does_not_have_is_refused(self):
        with self.assertRaisesRegex(ConversionError, "gone"):
            convert({"en": locale()}, upstream(**self.UP), {"$copies": ["gone"]})


class Source(unittest.TestCase):
    def test_the_header_names_it(self):
        out = convert({"en": locale({"k": "x"})}, upstream(values={}), {}, "agent-x-ios at ios-1.0.3-b2-3-g0123456789ab")
        self.assertIn("from agent-x-ios at ios-1.0.3-b2-3-g0123456789ab. DO NOT EDIT", out.files[converter.STRINGS_RES / "values" / "spiral.xml"])

    def test_another_commit_with_the_same_strings_is_no_change(self):
        old = "from agent-x-ios at ios-1.0.3-b2-3-g0123456789ab. DO NOT EDIT\nx"
        self.assertTrue(converter.same_content(old, old.replace("0123456789ab", "ffffffffffff").replace("b2-3", "b4-17")))
        self.assertFalse(converter.same_content(old, old.replace("\nx", "\ny")))


class Committed(unittest.TestCase):
    """The committed overrides.json holds against upstream's own resources."""

    def test_every_override_names_a_string_of_upstreams(self):
        own = Upstream.read(pathlib.Path(converter.ROOT))
        for name in json.loads((converter.HERE / "overrides.json").read_text()):
            if not name.startswith("$"):
                self.assertEqual(own.tag(name), "string", name)

    def test_a_call_is_dzvinok_in_every_ukrainian_text(self):
        """«дзвінок», never «виклик» (operator, 2026-12-22), Element's texts as the overrides leave them included."""
        files = {}
        for resources, name in ((converter.STRINGS_RES, converter.STRINGS_FILE), (converter.OVERRIDES_RES, converter.OVERRIDES_FILE)):
            Upstream.add(files, "values-uk", ET.parse(converter.ROOT / resources / "values-uk" / name).getroot())
        shown = {**Upstream.read(pathlib.Path(converter.ROOT)).resources["values-uk"], **files["values-uk"]}
        found = {name for name, (_, text) in shown.items() if "виклик" in str(text).lower()}
        # «Вас викликали»: a challenge in a game
        self.assertEqual(found, {"notification_interactive_post_challenge"})


def json_string_bytes(text):
    """The bytes a JSON string encoding writes for text, without its quotes, escaped as the SDK's spiral-json writes them."""
    short = {"\b", "\t", "\n", "\f", "\r", '"', "\\", "/"}
    return sum(2 if c in short else 6 if c < " " else len(c.encode()) for c in text)


class ChangeWording(unittest.TestCase):
    """Every locale's «Change» seed wording, its title's placeholder taken out, fits the SDK's bound (W9 limits.max_change_wording_bytes)."""

    KEY = "screen_room_interactive_post_seed"
    PLACEHOLDER = "%1$s"
    VECTORS = converter.ROOT / "libraries/spiralrules/src/test/resources/vectors/W9-post-artifact-vectors.json"
    # Locales without their own wording: en-US falls back to the base
    WITHOUT = {"values-en-rUS"}

    def test_the_escaped_bytes(self):
        self.assertEqual(json_string_bytes("Ab «»"), 7)
        self.assertEqual(json_string_bytes('"\\/\n'), 8)
        self.assertEqual(json_string_bytes("\x01"), 6)

    def test_every_locale_fits(self):
        limit = json.loads(self.VECTORS.read_text())["limits"]["max_change_wording_bytes"]
        res = converter.ROOT / converter.STRINGS_RES
        measured = {}
        carried = set()
        for directory in sorted(res.iterdir()):
            path = directory / converter.STRINGS_FILE
            if not path.exists():
                continue
            carried.add(directory.name)
            found = [e for e in ET.parse(path).getroot() if e.tag == "string" and e.attrib.get("name") == self.KEY]
            if not found:
                continue
            wording = converter.from_android_text(found[0].text or "")
            self.assertEqual(wording.count(self.PLACEHOLDER), 1, f"{directory.name}: one {self.PLACEHOLDER}")
            measured[directory.name] = json_string_bytes(wording.replace(self.PLACEHOLDER, ""))
        # The base and every translation Android carries: a locale that lost the key is a finding, not a pass
        self.assertIn("values", measured)
        self.assertEqual(set(measured), carried - self.WITHOUT)
        over = {name: size for name, size in measured.items() if size > limit}
        self.assertEqual(over, {}, f"past {limit} bytes")


if __name__ == "__main__":
    unittest.main()
