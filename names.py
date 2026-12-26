"""How people say "Gemini" in English and Hungarian, and phrases that must not wake the assistant."""
SOFT = {
    "en": ["Gemini", "Gemini.", "Gemini!", "Gemini?", "Gemini,"],
    "phonemes": ["dʒˈɛmɪnaɪ", "dʒˈɛmᵻnˌaɪ", "dʒˈɛmini", "dʒˈɛmɪni", "dʒˈɛmiːniː", "dʒˈɛmɪnˈaɪ", "dʒˈɛminaɪ", "dʒˈɛmɪniː",
        # Accents, and vowels that are swallowed or stretched when someone is in a hurry, tired or far away
        "dʒeminˈaɪ", "dʒemˈini", "dʒˈæmɪnaɪ", "dʒˈɪmɪnaɪ", "dʒˈɛmənaɪ", "dʒˈɛməni", "dʒˈɛmnaɪ", "dʒˈɛːmɪnˌaːɪ", "dʒˈeːmiːnaɪ", "dʒˈɛmɪnɒj", "tʃˈɛmɪnaɪ", "ʒˈɛmɪnaɪ", "ʒeminˈi",
        "dʒˈɛmnɪ", "dʒˈɛmni", "dʒəmˈini", "dʒˈɛmɪnɪ", "dʒˈɛmɪnə", "zˈɛmini", "dʒˈɛmɪnˌɛ"],
    "de": ["Dschemini", "Dscheminai", "Dschemminei!", "Dschemmini!"], "nl": ["Dzjemini", "Dzjeminai", "Dzjemmini!"],
    "hu": ["Dzsemini", "Dzseminaj", "Dzsemináj", "Dzsemini!", "Dzsemináj!"],
}
HARD = {"phonemes": ["ɡˈɛmini", "ɡˈɛmɪniː"], "de": ["Gemmini!"], "hu": ["Gemini", "Gemini!"]}
NAMES = {"soft": SOFT, "all": {k: v + HARD.get(k, []) for k, v in SOFT.items()}}
SIMILAR = ["Germany", "Jiminy", "Jimmy", "Jenny", "Gemma", "Jim and I", "Jamie and I", "Jemima", "feminine", "seminar", "chimney", "gem in a", "many", "mini", "Emily", "Rimini", "Houdini", "bikini", "jam and I", "Jeremy", "Jen and me", "gemstone",
    "enemy", "dominate", "lemon and I", "nominee", "Benjamin", "generally", "Germany and", "Jasmine", "jelly", "Remedy", "Eminem", "the minute", "genuine", "Yemen", "them and I", "James and I", "gymnast", "gem", "Jemmy", "Dominique",
    "gentleman", "generation", "geometry", "Jennifer", "gym and I", "jam in my", "Jimmy and I", "Gemma and I", "Jeremy and I", "eliminate", "dominant", "them in the", "in a minute", "I'm in it", "Stop"]
SIMILAR_HU = ["Rimini", "mini", "zsemle", "zsemlét", "dzsem", "dzsemet", "dzsemmel", "termini", "feminin", "semmi", "semmit", "semmi nincs", "ennyi", "mennyi", "csemege", "megint", "Jázmin", "Gemma", "kemény", "kémény", "remény", "német", "nemigen", "gépem", "gépemet",
    "hét mini", "bikini", "zseni", "zseniális", "Zsani", "Dzsenni", "Jeremi", "tegyem ide", "legyen itt", "leszek itt", "nem mind", "nem innen", "Németország", "zsebemben", "egy mini", "lemmini", "géppel"]
COMMON = ["Hey there", "Hey Siri", "Okay Google", "Alexa", "What's up", "Hey Jarvis", "Computer", "Come here", "Hey guys", "I don't know"]
COMMON_HU = ["Figyelj", "Szia", "Várj már", "Mi a helyzet?", "Jó napot", "Mit csinálsz", "Nem tudom", "Gyere ide"]
