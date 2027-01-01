package com.jarvis.tr

import java.util.Locale

/**
 * Türkçe ekleri ve ünsüz yumuşamasını (Burağa -> burak, Mehmede -> mehmet vb.)
 * temizleyerek uygulama, kişi ve ekran öğelerini yüksek doğrulukla eşleştirir.
 */
object TurkishText {
    val trLocale = Locale("tr", "TR")

    fun normalize(input: String): String {
        return input.lowercase(trLocale)
            .replace("'", " ")
            .replace("’", " ")
            .replace("ı", "i")
            .replace("ğ", "g")
            .replace("ü", "u")
            .replace("ş", "s")
            .replace("ö", "o")
            .replace("ç", "c")
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /**
     * Türkçe çekim eklerini keser ve ünsüz yumuşaması varyantları üretir.
     * Örn: "burağa" -> ["buraga", "burag", "burak"]
     */
    fun stemVariants(raw: String): Set<String> {
        val base = normalize(raw).replace(" ", "")
        if (base.isEmpty()) return emptySet()

        val result = linkedSetOf(base)
        val suffixes = listOf(
            "nin", "nun", "dan", "den", "tan", "ten", "yla", "yle",
            "ya", "ye", "yi", "yu", "da", "de", "ta", "te", "in", "un",
            "a", "e", "i", "u"
        )
        for (suf in suffixes) {
            if (base.length > suf.length + 2 && base.endsWith(suf)) {
                val stem = base.dropLast(suf.length)
                result.add(stem)
                // Ünsüz yumuşaması ters dönüşümü (burağ -> burak, mehmed -> mehmet, kitab -> kitap)
                when {
                    stem.endsWith("g") -> result.add(stem.dropLast(1) + "k")
                    stem.endsWith("d") -> result.add(stem.dropLast(1) + "t")
                    stem.endsWith("b") -> result.add(stem.dropLast(1) + "p")
                    stem.endsWith("c") -> result.add(stem.dropLast(1) + "c")
                }
            }
        }
        // Düz kelime sonunda yumuşak harf varsa
        if (base.length > 3) {
            if (base.endsWith("g")) result.add(base.dropLast(1) + "k")
            if (base.endsWith("d")) result.add(base.dropLast(1) + "t")
            if (base.endsWith("b")) result.add(base.dropLast(1) + "p")
        }
        return result
    }

    fun matches(candidate: String, query: String): Boolean {
        val normCand = normalize(candidate)
        if (normCand.isEmpty()) return false
        val normCandNoSpace = normCand.replace(" ", "")
        val variants = stemVariants(query)
        if (variants.isEmpty()) return false

        for (v in variants) {
            if (v.length < 2) continue
            if (normCand == v || normCandNoSpace == v) return true
            if (normCand.split(" ").any { it == v || it.startsWith(v) }) return true
            if (normCand.contains(v)) return true
        }
        return false
    }
}
