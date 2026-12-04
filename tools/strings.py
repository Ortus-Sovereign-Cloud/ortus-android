# Makes the app's string resources from the iOS catalogs (one source of
# texts for both phones), run from the repository's root:
#
#   python3 tools/strings.py ../ortus-ios/Ortus/Resources
#
# Localizable.strings gives <string>s: keys with dots become underscores,
# %@ and %lld (also numbered, %1$@) become numbered Android placeholders.
# Localizable.stringsdict gives <plurals> (CLDR categories zero, one, two,
# few, many, other, as each language has them); a plural a language's
# stringsdict lacks is made from its .strings text. What only Android has
# (its notification channels, a few screens of its own) is written by hand
# in values[-xx]/strings_android.xml, which this script never touches; a
# key there must not come from iOS too (the build would refuse the two).
import os, plistlib, re, sys

src = sys.argv[1]
langs = {"en": "values", "pl": "values-pl", "uk": "values-uk", "de": "values-de", "fr": "values-fr", "ar": "values-ar", "es": "values-es", "it": "values-it"}
CATEGORIES = ["zero", "one", "two", "few", "many", "other"]
line_pat = re.compile(r'^"(.+?)" = "(.*)";$')
spec = re.compile(r"%(?:(\d+)\$)?(@|lld|ld|d)")


def name(key):
    return re.sub(r"\s*%(?:\d+\$)?(?:@|lld|ld|d)", "", key).strip().replace(".", "_")


def android(value):
    """A text with Android's numbered placeholders, escaped for a resource."""
    n = 0

    def place(m):
        nonlocal n
        n += 1
        k = m.group(1) or str(n)
        return f"%{k}$" + ("s" if m.group(2) == "@" else "d")

    value = spec.sub(place, value)
    value = value.replace("&", "&amp;").replace("<", "&lt;").replace("'", "\\'").replace('"', '\\"')
    if value.startswith("@") or value.startswith("?"):
        value = "\\" + value
    return value


def strings(lang):
    out = {}
    for line in open(os.path.join(src, f"{lang}.lproj/Localizable.strings"), encoding="utf-8"):
        m = line_pat.match(line.strip())
        if m:
            out[name(m.group(1))] = m.group(2).replace('\\"', '"')
    return out


def plurals(lang):
    """Each plural's text by CLDR category."""
    path = os.path.join(src, f"{lang}.lproj/Localizable.stringsdict")
    if not os.path.exists(path):
        return {}
    out = {}
    for key, entry in plistlib.load(open(path, "rb")).items():
        fmt = entry["NSStringLocalizedFormatKey"]
        forms = {}
        for var, rules in entry.items():
            if not isinstance(rules, dict):
                continue
            for cat in CATEGORIES:
                if cat in rules:
                    forms[cat] = fmt.replace(f"%#@{var}@", rules[cat])
        out[name(key)] = forms
    return out


def kept_by_hand(folder):
    path = f"app/src/main/res/{folder}/strings_android.xml"
    if not os.path.exists(path):
        return set()
    return set(re.findall(r'<(?:string|plurals) name="([^"]+)"', open(path, encoding="utf-8").read()))


plural_keys = set(plurals("en"))
for lang, folder in langs.items():
    texts, forms = strings(lang), plurals(lang)
    clash = (set(texts) | set(forms)) & kept_by_hand(folder)
    if clash:
        sys.exit(f"strings.py: {folder}/strings_android.xml repeats {sorted(clash)} from iOS; remove them there")
    out = ['<?xml version="1.0" encoding="utf-8"?>', "<!-- Made by tools/strings.py from ortus-ios; edit there (Android's own texts: strings_android.xml). -->", "<resources>"]
    for key, value in texts.items():
        if key in plural_keys:
            continue
        out.append(f'    <string name="{key}">{android(value)}</string>')
    for key in sorted(plural_keys):
        # This language's forms; else its plain text for every number.
        got = forms.get(key) or {"other": texts.get(key) or plurals("en")[key]["other"]}
        out.append(f'    <plurals name="{key}">')
        for cat in CATEGORIES:
            if cat in got:
                out.append(f'        <item quantity="{cat}">{android(got[cat])}</item>')
        out.append("    </plurals>")
    out.append("</resources>")
    os.makedirs(f"app/src/main/res/{folder}", exist_ok=True)
    open(f"app/src/main/res/{folder}/strings.xml", "w", encoding="utf-8").write("\n".join(out) + "\n")
