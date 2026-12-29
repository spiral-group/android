#!/usr/bin/env python3
#
# Copyright 2026 the Spiral authors.
#
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Convert Spiral's own iOS strings into Android resources. The iOS tables stay the source.

    tools/spiral/strings/ios_to_android.py [--ios <agent-x-ios checkout>]           write
    tools/spiral/strings/ios_to_android.py --check [--ios <agent-x-ios checkout>]   exit 1 if a file is out of date

Reads every <locale>.lproj/Untranslated.strings and .stringsdict (Spiral's tables; Localizable.* is Element's and
comes to Android from Localazy with upstream). Writes:

- libraries/spiral-strings/src/main/res/values*/spiral.xml: Spiral's keys;
- app/src/main/res/values*/spiral_overrides.xml: Spiral's words for Element's keys. A resource of the app wins over
  the same resource of a library, so no upstream file changes. They are the keys a locale's iOS table carries for an
  upstream key (as L10n.tr reads them), and the list in overrides.json for the ones that name Element.

Where a key goes, by its name:
- upstream's on iOS (Localizable) and on Android: an override, when its placeholders match Element's;
- upstream's on iOS only: dropped, Android has no place that shows it;
- Spiral's, not used by upstream's Android resources: kept as it is;
- Spiral's, and upstream's Android resources happen to use it for something else: gets the prefix `spiral_`.
- Spiral's `X_spiral`, where `X` is a string of Element's Android resources (a twin): kept, and also written as an
  override of `X` in every locale, so Element's screens (recovery key, device confirmation, reset, sign-out) read Spiral's
  words as iOS's do. Its placeholders must match Element's. An entry in overrides.json for `X` wins.

`$android` in overrides.json: Spiral's own strings that only fit an iPhone, or are untrue on Android, with Android's words
for the languages that have them. The other languages get none and fall back to the base, unless `"$others": "ios"` says they
keep iOS's own words (for a string Android only says more of, in the languages it has words for). null drops the key.

`$android_only` in overrides.json: Spiral's strings for what only Android has (iOS has no place for them), in iOS's format,
for the languages that have them; the others fall back to the base. A key iOS has is refused: that is `$android`. A run names
the texts of both lists that have words in some languages and not in all.

`$copies` in overrides.json: Element's strings a Spiral screen shows too, but that live in a module it doesn't depend on.
They are copied into libraries/spiral-strings as `spiral_<name>`, in upstream's own translations, or in iOS's words in a locale
whose table has the key, as the override of Element's own has them.
`$copies_from`: {name: git revision} for a copy that upstream has since deleted: it is read from the last release of
Element's that had it, so a Spiral screen keeps upstream's words and translations.
`$lost_since`: a release from before Element's string sync dropped translations of texts it still shows (2026-12-14: «Chats», «Mark as
read» in English in up to 32 languages). Each one whose English is still the same is put back as an override, until upstream has it again.

Python 3 standard library only.
"""

import argparse
import json
import pathlib
import plistlib
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

ROOT = pathlib.Path(__file__).resolve().parents[3]
HERE = pathlib.Path(__file__).resolve().parent
STRINGS_RES = pathlib.PurePath("libraries/spiral-strings/src/main/res")
OVERRIDES_RES = pathlib.PurePath("app/src/main/res")
STRINGS_FILE = "spiral.xml"
OVERRIDES_FILE = "spiral_overrides.xml"
BASE = "en"

# An iOS locale and upstream's directory for the same language. zh-Hans is `values-zh` and Indonesian `values-in`, as
# upstream has them: an override must use upstream's own qualifier.
QUALIFIERS = {
    "en": "",
    "en-US": "en-rUS",
    "id": "in",
    "pt-BR": "pt-rBR",
    "zh-Hans": "zh",
    "zh-Hant-TW": "zh-rTW",
}

# The iOS tests' own fixtures.
EXCLUDED = {"untranslated", "untranslated_plural"}

CATEGORIES = ("zero", "one", "two", "few", "many", "other")
# Languages whose plural rules have only `other`: neither platform ever picks another category in them, and lint refuses one.
ONLY_OTHER = {"id", "ja", "ko", "vi", "zh-Hans", "zh-Hant-TW"}
# Languages of ours whose plural rules have `zero`. iOS shows a `zero` in any language, Android only in these.
WITH_ZERO = {"ar", "cy"}
NAME = re.compile(r"[a-z][a-z0-9_]*\Z")
SPECIFIER = re.compile(r"%(?:(?P<index>\d+)\$)?(?P<flags>[-+0#]*\d*(?:\.\d+)?)(?:hh|h|ll|l|q|z|t|j)?(?P<conv>[@A-Za-z%])")
CONVERSIONS = {"@": "s", "s": "s", "d": "d", "i": "d", "u": "d", "x": "x", "X": "X", "f": "f", "e": "e", "g": "g"}
VARIABLE = re.compile(r"%(?:\d+\$)?#@(\w+)@")
# A Spiral key `X_spiral` whose stem `X` is a string of Element's Android resources: Spiral's words for `X`.
TWIN = "_spiral"

HEADER = """<?xml version="1.0" encoding="utf-8"?>
<!--
  ~ Copyright 2026 the Spiral authors.
  ~
  ~ SPDX-License-Identifier: AGPL-3.0-or-later
  ~
  ~ AUTOGENERATED by tools/spiral/strings/ios_to_android.py from {source}. DO NOT EDIT MANUALLY:
  ~ change the string there and run the script.
  -->
"""


class ConversionError(Exception):
    pass


# ---------- reading iOS ----------

_STRINGS_TOKEN = re.compile(
    r"""\s+
      | /\*.*?\*/
      | //[^\n]*
      | "(?P<key>(?:[^"\\]|\\.)*)"\s*=\s*"(?P<value>(?:[^"\\]|\\.)*)"\s*;
    """,
    re.VERBOSE | re.DOTALL,
)
_STRINGS_ESCAPE = re.compile(r"\\(?:U([0-9A-Fa-f]{4})|(.))", re.DOTALL)
_STRINGS_ESCAPES = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "'": "'", "\\": "\\"}


def _unescape_ios(text):
    def one(match):
        if match[1]:
            return chr(int(match[1], 16))
        if match[2] not in _STRINGS_ESCAPES:
            raise ConversionError(f"unknown escape \\{match[2]} in {text!r}")
        return _STRINGS_ESCAPES[match[2]]

    return _STRINGS_ESCAPE.sub(one, text)


def parse_strings(text):
    """A .strings table as {key: value}. Anything that is neither a comment nor a pair is an error, as is a repeated key."""
    result = {}
    position = 0
    while position < len(text):
        match = _STRINGS_TOKEN.match(text, position)
        if not match:
            line = text.count("\n", 0, position) + 1
            raise ConversionError(f"line {line}: cannot read {text[position:position + 60]!r}")
        if match["key"] is not None:
            key = _unescape_ios(match["key"])
            if key in result:
                raise ConversionError(f"{key}: twice in one table")
            result[key] = _unescape_ios(match["value"])
        position = match.end()
    return result


def read_locale(directory, table):
    """(strings, plurals) of one table in one .lproj."""
    strings, plurals = {}, {}
    path = directory / f"{table}.strings"
    if path.exists():
        strings = parse_strings(path.read_text(encoding="utf-8"))
    path = directory / f"{table}.stringsdict"
    if path.exists():
        with open(path, "rb") as handle:
            plurals = plistlib.load(handle)
    return strings, plurals


# ---------- placeholders ----------


def convert_format(text):
    """(Android text, {argument index: conversion}). Unnumbered placeholders are numbered in order.

    Both platforms use printf, but iOS always formats, so it writes a literal percent as %%, while Android's
    getString(id) without arguments doesn't, so there it becomes a plain %.
    """
    arguments = {}
    numbered = unnumbered = False
    output = []
    position = 0
    while True:
        start = text.find("%", position)
        if start < 0:
            output.append(text[position:])
            break
        output.append(text[position:start])
        match = SPECIFIER.match(text, start)
        if not match:
            raise ConversionError(f"a lone % in {text!r} (write %%)")
        position = match.end()
        if match["conv"] == "%":
            if match[0] != "%%":
                raise ConversionError(f"{match[0]!r} in {text!r}")
            output.append("%%")
            continue
        conversion = CONVERSIONS.get(match["conv"])
        if conversion is None:
            raise ConversionError(f"placeholder {match[0]!r} in {text!r}")
        if match["index"]:
            numbered = True
            index = int(match["index"])
        else:
            unnumbered = True
            index = len(arguments) + 1
        if numbered and unnumbered:
            raise ConversionError(f"numbered and unnumbered placeholders in {text!r}")
        if arguments.setdefault(index, conversion) != conversion:
            raise ConversionError(f"argument {index} has two types in {text!r}")
        output.append(f"%{index}${match['flags']}{conversion}")
    joined = "".join(output)
    if not arguments:
        joined = joined.replace("%%", "%")
    return joined, arguments


def android_arguments(text):
    """{argument index: conversion} of an Android text: numbered placeholders, upstream has no others. A %1$@ that
    Localazy let through from iOS counts as %1$s."""
    return {int(match["index"]): CONVERSIONS.get(match["conv"], match["conv"]) for match in SPECIFIER.finditer(text.replace("%%", "")) if match["index"]}


def variables_of(entry):
    return VARIABLE.findall(entry["NSStringLocalizedFormatKey"])


def plural_resources(key, entry):
    """A .stringsdict entry as Android resources: ({plural key: {category: text}}, {string key: text}, arguments).

    One variable becomes one <plurals>, with the text round it repeated in each category. Android has no plural with
    two variables: each gets a <plurals> of its own (`<key>_<variable>`, its number renumbered to 1) and the key itself
    becomes a <string> that joins them: %1$s is the first variable of the format, %2$s the second. A translation that
    puts them in another order is refused (convert), as the caller passes them in the base's order.
    """
    fmt = entry["NSStringLocalizedFormatKey"]
    variables = VARIABLE.findall(fmt)
    if not variables or len(set(variables)) != len(variables):
        raise ConversionError(f"{key}: format {fmt!r}")
    rules = {}
    for variable in variables:
        rule = entry.get(variable)
        if not isinstance(rule, dict) or "other" not in rule:
            raise ConversionError(f"{key}.{variable}: no `other`")
        if rule.get("NSStringFormatSpecTypeKey") != "NSStringPluralRuleType":
            raise ConversionError(f"{key}.{variable}: not a plural rule")
        unknown = {name for name in rule if not name.startswith("NSString")} - set(CATEGORIES)
        if unknown:
            raise ConversionError(f"{key}.{variable}: categories {sorted(unknown)}")
        rules[variable] = {category: rule[category] for category in CATEGORIES if category in rule}

    if len(variables) == 1:
        (variable,) = variables
        converted = {}
        arguments = None
        for category, text in rules[variable].items():
            converted[category], own = convert_format(VARIABLE.sub(lambda _: text, fmt))
            if category == "other":
                arguments = own
        # A category may leave its number out (iOS's and Android's `one`, `zero`, `two`), never add another.
        for category in converted:
            _, own = convert_format(VARIABLE.sub(lambda _: rules[variable][category], fmt))
            if not own.items() <= arguments.items():
                raise ConversionError(f"{key}.{variable}.{category}: arguments {own}, `other` has {arguments}")
        return {key: converted}, {}, {key: arguments}

    plurals, arguments = {}, {}
    for variable in variables:
        name = f"{key}_{variable.lower()}"
        converted = {}
        for category, text in rules[variable].items():
            converted[category], own = convert_format(text)
            if len(own) > 1:
                raise ConversionError(f"{key}.{variable}: more than one argument")
            for index, conversion in own.items():
                converted[category] = converted[category].replace(f"%{index}$", "%1$")
                arguments[name] = {1: conversion}
        plurals[name] = converted
    position = iter(range(1, len(variables) + 1))
    joined, _ = convert_format(VARIABLE.sub(lambda _: f"%{next(position)}$@", fmt))
    arguments[key] = {index: "s" for index in range(1, len(variables) + 1)}
    return plurals, {key: joined}, arguments


# ---------- writing Android ----------


def android_text(text):
    """A resource's value, quoted as Localazy quotes upstream's, so whitespace survives. Lint wants the ellipsis character."""
    out = text.replace("...", "…").replace("\\", "\\\\").replace('"', '\\"').replace("'", "\\'").replace("\n", "\\n").replace("\t", "\\t")
    if out[:1] in ("@", "?"):
        out = "\\" + out
    if "\r" in out:
        raise ConversionError(f"a carriage return in {text!r}")
    return '"' + escape(out) + '"'


_ANDROID_ESCAPE = re.compile(r"\\(?:u([0-9A-Fa-f]{4})|(.))", re.DOTALL)


def from_android_text(text):
    """The inverse of android_text, for a value of upstream's."""
    text = text.strip()
    if len(text) >= 2 and text.startswith('"') and text.endswith('"'):
        text = text[1:-1]
    return _ANDROID_ESCAPE.sub(lambda m: chr(int(m[1], 16)) if m[1] else {"n": "\n", "t": "\t"}.get(m[2], m[2]), text)


def render(source, strings, plurals, untranslatable=frozenset(), tools_ignore=None):
    tools = f' xmlns:tools="http://schemas.android.com/tools" tools:ignore="{tools_ignore}"' if tools_ignore else ""
    lines = [HEADER.format(source=source) + f"<resources{tools}>"]
    for name in sorted(set(strings) | set(plurals)):
        if name in strings:
            flag = ' translatable="false"' if name in untranslatable else ""
            lines.append(f'  <string name="{name}"{flag}>{android_text(strings[name])}</string>')
        else:
            lines.append(f'  <plurals name="{name}">')
            for category in CATEGORIES:
                if category in plurals[name]:
                    lines.append(f'    <item quantity="{category}">{android_text(plurals[name][category])}</item>')
            lines.append("  </plurals>")
    lines.append("</resources>")
    return "\n".join(lines) + "\n"


def values_directory(locale):
    qualifier = QUALIFIERS.get(locale, locale)
    return f"values-{qualifier}" if qualifier else "values"


# ---------- upstream's Android resources ----------


class Upstream:
    """Element's own resources, one per qualifier: {values directory: {name: (tag, content)}}.

    The content is a string's text, a plural's {category: text}, or None for a text with markup."""

    def __init__(self, resources, retired=None, before=None):
        self.resources = resources
        # The Upstream of $lost_since, or None.
        self.before = before
        # {name: Upstream}: where a copy that upstream deleted is read from ($copies_from).
        self.retired = retired or {}

    @classmethod
    def read(cls, root):
        resources = {}
        for top in ("app", "appnav", "features", "libraries", "services"):
            for path in sorted((root / top).glob("**/src/main/res/values*/*.xml")):
                if "build" in path.relative_to(root).parts or path.name in (STRINGS_FILE, OVERRIDES_FILE):
                    continue
                cls.add(resources, path.parent.name, ET.parse(path).getroot())
        return cls(resources)

    @classmethod
    def read_revision(cls, root, revision):
        """The same resources as `read`, as they were at a git revision of this checkout."""

        def git(*args, stdin=None):
            result = subprocess.run(["git", "-C", str(root), *args], input=stdin, capture_output=True)
            if result.returncode:
                raise ConversionError(f"git {args[0]} at {revision}: {result.stderr.decode(errors='replace').strip()}")
            return result.stdout

        listed = git("ls-tree", "-r", "--name-only", revision, "--", "app", "appnav", "features", "libraries", "services")
        paths = [
            path for path in listed.decode().splitlines()
            if _RESOURCE.search(path) and "build" not in path.split("/") and pathlib.PurePath(path).name not in (STRINGS_FILE, OVERRIDES_FILE)
        ]
        batch = git("cat-file", "--batch", stdin="".join(f"{revision}:{path}\n" for path in paths).encode())
        resources, offset = {}, 0
        for path in paths:
            header_end = batch.index(b"\n", offset)
            size = int(batch[offset:header_end].split()[2])
            content = batch[header_end + 1:header_end + 1 + size]
            offset = header_end + 1 + size + 1
            cls.add(resources, pathlib.PurePath(path).parent.name, ET.fromstring(content))
        return cls(resources)

    @classmethod
    def add(cls, resources, directory, root):
        own = resources.setdefault(directory, {})
        for element in root:
            if element.tag in ("string", "plurals"):
                own[element.attrib["name"]] = (element.tag, cls.content(element))

    @staticmethod
    def content(element):
        if element.tag == "plurals":
            return {item.attrib["quantity"]: item.text or "" for item in element}
        return element.text or "" if len(element) == 0 else None

    def copy(self, directory, name):
        """The text of a string, or the {category: text} of a plural, unescaped; None where this language has none."""
        if name in self.retired:
            return self.retired[name].copy(directory, name)
        content = self.resources.get(directory, {}).get(name, (None, None))[1]
        if isinstance(content, dict):
            return {category: from_android_text(text) for category, text in content.items()}
        return None if content is None else from_android_text(content)

    def lost(self, directory):
        """{name: text} of the translations `before` had and this one hasn't, where the English text is still the same."""
        if self.before is None or directory == "values":
            return {}
        base, own = self.resources.get("values", {}), self.resources.get(directory, {})
        return {
            name: from_android_text(content)
            for name, (tag, content) in self.before.resources.get(directory, {}).items()
            if tag == "string" and content is not None and name in base and name not in own and base[name] == self.before.resources["values"].get(name)
        }

    def tag(self, name):
        return self.resources.get("values", {}).get(name, (None, None))[0]

    def text(self, directory, name):
        content = self.copy(directory, name)
        return content if isinstance(content, str) else None

    def arguments(self, name):
        text = self.text("values", name)
        return None if text is None else android_arguments(text)


_RESOURCE = re.compile(r"/src/main/res/values[^/]*/[^/]+\.xml$")


# ---------- the conversion ----------


class Output:
    def __init__(self):
        self.files = {}
        self.notes = []
        self.strings = 0
        self.plurals = 0


def with_android_only(ios, own, problems):
    """`$android_only`: Spiral's strings for what only Android has, which no iOS table has a place for; read as if iOS had them."""
    if not own:
        return ios
    tables = {locale: {**tables, "spiral": (dict(tables["spiral"][0]), tables["spiral"][1])} for locale, tables in ios.items()}
    for key, words in own.items():
        if key in ios[BASE]["spiral"][0] or key in ios[BASE]["spiral"][1]:
            problems.append(f"overrides.json: $android_only: {key} is a string of iOS's: use $android")
        elif BASE not in words:
            problems.append(f"overrides.json: $android_only: {key}: no {BASE}")
        elif set(words) - set(ios):
            problems.append(f"overrides.json: $android_only: {key}: no locale {sorted(set(words) - set(ios))}")
        else:
            for locale, text in words.items():
                tables[locale]["spiral"][0][key] = text
    return tables


def convert(ios, upstream, overrides, source="agent-x-ios"):
    """`ios` is {locale: {"spiral": (strings, plurals), "upstream": (strings, plurals)}}. Returns an Output."""
    out = Output()
    problems = []
    if BASE not in ios:
        raise ConversionError(f"no {BASE} tables")

    upstream_ios = set(ios[BASE]["upstream"][0]) | set(ios[BASE]["upstream"][1])
    ios = with_android_only(ios, overrides.get("$android_only", {}), problems)
    base_strings, base_plurals = ios[BASE]["spiral"]
    base_keys = (set(base_strings) | set(base_plurals)) - EXCLUDED
    both = set(base_strings) & set(base_plurals)
    if both:
        problems.append(f"both a string and a plural: {sorted(both)}")

    for name, rule in overrides.items():
        if not name.startswith("$") and set(rule.get("replace_in", {})) - set(ios):
            problems.append(f"overrides.json: {name}: replace_in: no locale {sorted(set(rule['replace_in']) - set(ios))}")

    android = overrides.get("$android", {})
    for key, words in android.items():
        if key not in base_strings:
            problems.append(f"overrides.json: $android: {key} is no string of {BASE}")
        elif words is not None and BASE not in words:
            problems.append(f"overrides.json: $android: {key}: no {BASE}")
        elif words is not None and words.get("$others", "ios") != "ios":
            problems.append(f"overrides.json: $android: {key}: $others is \"ios\" or absent")

    def name_of(key):
        if not NAME.match(key):
            raise ConversionError(f"{key}: not an Android resource name")
        return f"spiral_{key}" if upstream.tag(key) else key

    def build(locale):
        """({key: (text, arguments)}, {key: ({category: text}, arguments)}) of a locale, by iOS key."""
        strings, plurals = ios[locale]["spiral"]
        converted, converted_plurals = {}, {}
        for key, value in strings.items():
            if key in EXCLUDED:
                continue
            if key in android:
                words = android[key] or {}
                if locale in words or words.get("$others") != "ios":
                    value = words.get(locale)
                if value is None:
                    continue
            try:
                converted[key] = convert_format(value)
            except ConversionError as error:
                problems.append(f"{locale}: {key}: {error}")
        for key, entry in plurals.items():
            if key in EXCLUDED:
                continue
            try:
                own_plurals, own_strings, arguments = plural_resources(key, entry)
            except ConversionError as error:
                problems.append(f"{locale}: {error}")
                continue
            base_entry = base_plurals.get(key)
            if base_entry and variables_of(entry) != variables_of(base_entry):
                problems.append(f"{locale}: {key}: variables {variables_of(entry)}, {BASE} has {variables_of(base_entry)}")
                continue
            if locale not in WITH_ZERO and any("zero" in rule for rule in entry.values() if isinstance(rule, dict)):
                problems.append(f"{locale}: {key}: a `zero`, which Android never picks in this language")
                continue
            for name, text in own_strings.items():
                converted[name] = (text, arguments[name])
            for name, categories in own_plurals.items():
                if locale in ONLY_OTHER:
                    categories = {"other": categories["other"]}
                converted_plurals[name] = (categories, arguments.get(name, {}))
        return converted, converted_plurals

    base_built = build(BASE)
    out.strings, out.plurals = len(base_built[0]), len(base_built[1])
    # Spiral's words for Element's screens: `X_spiral` is what iOS shows where Element shows `X`. An entry of overrides.json
    # for `X` wins; the twin wins over a locale's own iOS words for `X`.
    explicit = {name for name in overrides if not name.startswith("$")}
    twins = sorted(
        key for key in base_built[0] if key.endswith(TWIN) and upstream.tag(key.removesuffix(TWIN)) and key.removesuffix(TWIN) not in explicit
    )
    dropped = set()

    for locale in sorted(ios):
        directory = values_directory(locale)
        strings, plurals = base_built if locale == BASE else build(locale)
        own_strings, own_plurals, override_strings, override_plurals = {}, {}, {}, {}
        for group, base_group, own, override in (
            (strings, base_built[0], own_strings, override_strings),
            (plurals, base_built[1], own_plurals, override_plurals),
        ):
            for key, (content, arguments) in group.items():
                if key in upstream_ios:
                    tag = upstream.tag(key)
                    if tag is None:
                        dropped.add(key)
                    elif (tag == "string") != (group is strings):
                        problems.append(f"{locale}: {key}: a {tag} on Android")
                    elif tag == "string" and upstream.arguments(key) is not None and arguments != upstream.arguments(key):
                        problems.append(f"{locale}: {key}: arguments {arguments}, Element's has {upstream.arguments(key)}")
                    else:
                        override[key] = content
                    continue
                if key not in base_group:
                    problems.append(f"{locale}: {key}: not in {BASE}")
                    continue
                if arguments != base_group[key][1]:
                    problems.append(f"{locale}: {key}: arguments {arguments}, {BASE} has {base_group[key][1]}")
                try:
                    own[name_of(key)] = content
                except ConversionError as error:
                    problems.append(str(error))
        for name in overrides.get("$copies", []):
            own = strings.get(name) or plurals.get(name)
            content = own[0] if own else upstream.copy(directory, name)
            if content is not None:
                (own_plurals if isinstance(content, dict) else own_strings)[f"spiral_{name}"] = content
            elif locale == BASE:
                problems.append(f"overrides.json: {name}: no text of upstream's to copy")
        out.files[STRINGS_RES / directory / STRINGS_FILE] = render(source, own_strings, own_plurals)

        for key in twins:
            stem = key.removesuffix(TWIN)
            if upstream.tag(stem) != "string":
                problems.append(f"{locale}: {key}: Element's {stem} is a {upstream.tag(stem)}")
            elif key not in strings:
                if locale != "en-US":
                    problems.append(f"{locale}: {key}: no words for Element's {stem}")
            elif strings[key][1] != (upstream.arguments(stem) or {}):
                problems.append(f"{locale}: {key}: arguments {strings[key][1]}, Element's {stem} has {upstream.arguments(stem)}")
            else:
                override_strings[stem] = strings[key][0]

        # Not where a rule rewrites Element's words: the rule reads what upstream has now, and the old words would stand as they were
        override_strings.update({
            name: text for name, text in upstream.lost(directory).items() if name not in override_strings and name not in overrides
        })
        untranslatable = set()
        for name, rule in overrides.items():
            if name.startswith("$"):
                continue
            try:
                text = override_text(name, rule, locale, directory, strings, upstream)
            except ConversionError as error:
                problems.append(f"{locale}: {error}")
                continue
            if text is not None:
                override_strings[name] = text
                if rule.get("translatable") is False:
                    untranslatable.add(name)
        if override_strings or override_plurals:
            # Upstream keeps each in a library, with its default, and uses it there: lint sees neither from the app module.
            ignore = "UnusedResources" if locale == BASE else "ExtraTranslation,MissingDefaultResource,UnusedResources"
            out.files[OVERRIDES_RES / directory / OVERRIDES_FILE] = render(source, override_strings, override_plurals, untranslatable, ignore)

    if problems:
        raise ConversionError("\n".join(problems))
    languages = set(ios) - {"en-US"}
    partly = sorted(
        key for key, words in {**android, **overrides.get("$android_only", {})}.items()
        if words and len(words) > 1 and words.get("$others") != "ios" and languages - set(words)
    )
    if partly:
        out.notes.append(f"not in every language yet: {', '.join(partly)}")
    prefixed = sorted(key for key in base_keys if upstream.tag(key) and key not in upstream_ios)
    if prefixed:
        out.notes.append(f"prefixed with spiral_ (Element's Android uses the name): {', '.join(prefixed)}")
    if dropped:
        out.notes.append(f"dropped, upstream keys only iOS has: {', '.join(sorted(dropped))}")
    return out


def override_text(name, rule, locale, directory, strings, upstream):
    """Spiral's words for one of Element's strings in one locale, or None where upstream has nothing to override."""
    if upstream.tag(name) != "string":
        raise ConversionError(f"overrides.json: {name} is no string of upstream's")
    if "text" in rule:
        text = rule["text"] if locale == BASE else None
    elif "ios" in rule:
        # Every locale the iOS table has, so that no locale falls back to Element's translation.
        entry = strings.get(rule["ios"])
        if entry is None and locale == "en-US":
            return None
        if entry is None:
            raise ConversionError(f"overrides.json: {name}: no {rule['ios']}")
        text = entry[0]
    elif "replace" in rule or "replace_in" in rule:
        # `replace_in` alone mends those locales' translations only (a typo in one of them); the others get no override
        if "replace" not in rule and locale not in rule["replace_in"]:
            return None
        text = upstream.text(directory, name)
        # A locale's own words first, each of which must be there; then everyone's, on what that left.
        for old, new in rule.get("replace_in", {}).get(locale, {}).items():
            if text is None or old not in text:
                raise ConversionError(f"overrides.json: {name}: replace_in: no {old!r} in {text!r}")
            text = text.replace(old, new)
        if text is None:
            return None
        for old, new in rule.get("replace", {}).items():
            text = text.replace(old, new)
        if text == upstream.text(directory, name):
            raise ConversionError(f"overrides.json: {name}: nothing to replace in {text!r}")
    else:
        raise ConversionError(f"overrides.json: {name}: one of text, ios, replace, replace_in")
    if text is None:
        return None
    arguments = android_arguments(text)
    expected = upstream.arguments(name) or {}
    if arguments != expected and not (rule.get("drops_arguments") and arguments.items() <= expected.items()):
        raise ConversionError(f"overrides.json: {name}: arguments {arguments}, Element's has {expected}")
    return text


def read_ios(checkout):
    localizations = checkout / "ElementX" / "Resources" / "Localizations"
    if not localizations.is_dir():
        sys.exit(f"ios_to_android: no iOS strings at {localizations} (pass --ios <agent-x-ios checkout>)")
    ios = {}
    for directory in sorted(localizations.glob("*.lproj")):
        locale = directory.name.removesuffix(".lproj")
        spiral = read_locale(directory, "Untranslated")
        if spiral == ({}, {}):
            continue
        ios[locale] = {"spiral": spiral, "upstream": read_locale(directory, "Localizable")}
    return ios


def source_of(checkout):
    """The last commit that touched the iOS strings, as `git describe` names it, for the headers. Uncommitted changes there
    are refused: the header would name a commit the file didn't come from."""

    def git(*args):
        result = subprocess.run(["git", "-C", str(checkout), *args], capture_output=True, text=True)
        if result.returncode:
            sys.exit(f"ios_to_android: {checkout} is not a git checkout")
        return result.stdout.strip()

    path = "ElementX/Resources/Localizations"
    if git("status", "--porcelain", "--", path):
        sys.exit(f"ios_to_android: uncommitted changes in {checkout}: {path}")
    commit = git("log", "-1", "--format=%H", "--", path)
    return f"agent-x-ios at {git('describe', '--tags', '--long', '--always', '--abbrev=12', commit)}"


def same_content(a, b):
    """A file is behind iOS when its content differs, not when iOS's history moved without changing it."""
    return _SOURCE.sub("", a) == _SOURCE.sub("", b)


_SOURCE = re.compile(r" at \S*[0-9a-f]{12}(?=[,. ])")


def existing_files(root):
    found = set()
    for base, name in ((STRINGS_RES, STRINGS_FILE), (OVERRIDES_RES, OVERRIDES_FILE)):
        found |= {path.relative_to(root) for path in (root / base).glob(f"values*/{name}")}
    return found


def main():
    parser = argparse.ArgumentParser(description="Convert Spiral's iOS strings into Android resources.")
    parser.add_argument("--check", action="store_true", help="write nothing; exit 1 if a file is out of date")
    parser.add_argument("--ios", type=pathlib.Path, default=ROOT.parent / "agent-x-ios", help="the agent-x-ios checkout")
    args = parser.parse_args()

    try:
        ios = read_ios(args.ios)
        overrides = json.loads((HERE / "overrides.json").read_text(encoding="utf-8"))
        upstream = Upstream.read(ROOT)
        revisions = {}
        for name, revision in overrides.get("$copies_from", {}).items():
            if revision not in revisions:
                revisions[revision] = Upstream.read_revision(ROOT, revision)
            upstream.retired[name] = revisions[revision]
        if revision := overrides.get("$lost_since"):
            upstream.before = Upstream.read_revision(ROOT, revision)
        out = convert(ios, upstream, overrides, source_of(args.ios))
    except ConversionError as error:
        sys.exit(f"ios_to_android: {error}")

    files = {pathlib.Path(path): text for path, text in out.files.items()}
    stale = sorted(existing_files(ROOT) - set(files))
    changed = sorted(
        p for p, text in files.items() if not (ROOT / p).exists() or not same_content((ROOT / p).read_text(encoding="utf-8"), text)
    )
    for note in out.notes:
        print(f"note: {note}")
    print(f"{out.strings} strings, {out.plurals} plurals, {len(ios)} locales, {len(files)} files")
    if args.check:
        for path in changed:
            print(f"out of date: {path}")
        for path in stale:
            print(f"no longer generated: {path}")
        sys.exit(1 if changed or stale else 0)
    for path in changed:
        (ROOT / path).parent.mkdir(parents=True, exist_ok=True)
        (ROOT / path).write_text(files[path], encoding="utf-8")
    for path in stale:
        (ROOT / path).unlink()
    print(f"wrote {len(changed)}, removed {len(stale)}")


if __name__ == "__main__":
    main()
