package io.github.xororz.localdream.data

/**
 * UI piece mode: SD 1.5 can't make plain UI shapes from words (a "blank button"
 * turns into a medallion), but it paints well over a rough sketch. Each piece is a
 * simple SVG drawn at the engine size; the studio paints over it at ~0.5 strength,
 * then clears the background and trims.
 */
object EaselUiPieces {
    data class Swatch(val name: String, val main: String, val light: String)
    data class Piece(val name: String, val wide: Boolean, val words: String)

    val swatches = listOf(
        Swatch("Red", "#b3202a", "#e0545b"),
        Swatch("Teal", "#2f8f9b", "#8fd3dc"),
        Swatch("Green", "#2e8b3e", "#7fd38c"),
        Swatch("Purple", "#6a3aa0", "#b08ae0"),
        Swatch("Blue", "#2457b3", "#7fa6ec"),
        Swatch("Black", "#262626", "#6a6a6a"),
    )

    val pieces = listOf(
        Piece("Button", true, "game ui button, rounded rectangle, glossy, gold trim border all the way around, blank empty face"),
        Piece("Banner", true, "ribbon banner scroll with folded ends, satin, gold edges, blank empty middle"),
        Piece("Bar", true, "game ui meter bar frame, long thin horizontal bar, polished gold metal frame, empty dark inside"),
        Piece("Panel", false, "game ui panel frame, ornate border, gold corners, plain empty center"),
        Piece("Badge", false, "round game ui badge, gold rim, glossy enamel center, blank"),
        Piece("Star", false, "shiny five pointed star, glossy highlight, bold outline"),
        Piece("Icon tile", false, "rounded square app icon tile, glossy, gold rim, blank"),
    )

    /** Text used when the prompt box is empty. */
    fun prompt(p: Piece, s: Swatch) =
        "${p.words}, ${s.name.lowercase()} color, front view, single object, plain white background, flat vector, clean, high quality"

    const val NEGATIVE = "text, letters, words, numbers, emblem, symbols, pattern in center, watermark, photo, blurry, lowres, multiple objects, perspective"

    fun svg(p: Piece, s: Swatch, w: Int, h: Int): String {
        val gold = "#d4af37"; val dark = "#2a1410"
        val cx = w / 2f; val cy = h / 2f
        val body = when (p.name) {
            "Button" -> {
                val bw = w * 0.82f; val bh = minOf(h * 0.36f, bw * 0.3f); val x = cx - bw / 2; val y = cy - bh / 2; val r = bh / 2
                val t = bh * 0.11f  // a thick, complete trim ring
                """<rect x="$x" y="$y" width="$bw" height="$bh" rx="$r" fill="$gold"/>
                   <rect x="${x + t}" y="${y + t}" width="${bw - 2 * t}" height="${bh - 2 * t}" rx="${r - t}" fill="${s.main}"/>
                   <rect x="${x + 2.2f * t}" y="${y + 1.8f * t}" width="${bw - 4.4f * t}" height="${bh * 0.28f}" rx="${bh * 0.14f}" fill="${s.light}" opacity="0.8"/>"""
            }
            "Banner" -> {
                val l = w * 0.16f; val rr = w * 0.84f; val top = cy - h * 0.12f; val bot = cy + h * 0.12f; val sag = h * 0.07f
                """<polygon points="${w * 0.05f},${top + h * 0.08f} $l,${top + h * 0.08f} $l,${bot + h * 0.08f} ${w * 0.05f},${bot + h * 0.08f} ${w * 0.1f},${cy + h * 0.08f}" fill="$dark" opacity="0.55"/>
                   <polygon points="${w * 0.95f},${top + h * 0.08f} $rr,${top + h * 0.08f} $rr,${bot + h * 0.08f} ${w * 0.95f},${bot + h * 0.08f} ${w * 0.9f},${cy + h * 0.08f}" fill="$dark" opacity="0.55"/>
                   <path d="M$l $top Q$cx ${top - sag} $rr $top L$rr $bot Q$cx ${bot - sag} $l $bot Z" fill="$gold"/>
                   <path d="M${l + 10} ${top + 10} Q$cx ${top - sag + 10} ${rr - 10} ${top + 10} L${rr - 10} ${bot - 10} Q$cx ${bot - sag - 10} ${l + 10} ${bot - 10} Z" fill="${s.main}"/>"""
            }
            "Bar" -> {
                val bw = w * 0.9f; val bh = h * 0.2f; val x = cx - bw / 2; val y = cy - bh / 2
                """<rect x="$x" y="$y" width="$bw" height="$bh" rx="${bh / 2}" fill="$gold"/>
                   <rect x="${x + bh * 0.25f}" y="${y + bh * 0.22f}" width="${bw - bh * 0.5f}" height="${bh * 0.56f}" rx="${bh * 0.28f}" fill="$dark"/>
                   <circle cx="${x + bh * 0.25f}" cy="$cy" r="${bh * 0.36f}" fill="#c79a2e"/><circle cx="${x + bw - bh * 0.25f}" cy="$cy" r="${bh * 0.36f}" fill="#c79a2e"/>"""
            }
            "Panel" -> {
                val m = w * 0.08f; val t = w * 0.06f
                """<rect x="$m" y="$m" width="${w - 2 * m}" height="${h - 2 * m}" rx="${t}" fill="$gold"/>
                   <rect x="${m + t}" y="${m + t}" width="${w - 2 * m - 2 * t}" height="${h - 2 * m - 2 * t}" rx="${t / 2}" fill="${s.main}"/>
                   <rect x="${m + 2 * t}" y="${m + 2 * t}" width="${w - 2 * m - 4 * t}" height="${h - 2 * m - 4 * t}" fill="#f6ead2"/>"""
            }
            "Badge" -> {
                val r = minOf(w, h) * 0.38f
                """<circle cx="$cx" cy="$cy" r="$r" fill="$gold"/><circle cx="$cx" cy="$cy" r="${r * 0.82f}" fill="${s.main}"/>
                   <ellipse cx="$cx" cy="${cy - r * 0.35f}" rx="${r * 0.5f}" ry="${r * 0.22f}" fill="${s.light}" opacity="0.7"/>"""
            }
            "Star" -> {
                val r = minOf(w, h) * 0.42f; val ri = r * 0.45f
                fun pts(rad: Float, inner: Float) = (0 until 10).joinToString(" ") { i ->
                    val a = Math.PI / 5 * i - Math.PI / 2; val rr2 = if (i % 2 == 0) rad else inner
                    "${cx + rr2 * Math.cos(a).toFloat()},${cy + rr2 * Math.sin(a).toFloat()}"
                }
                """<polygon points="${pts(r, ri)}" fill="$dark"/><polygon points="${pts(r * 0.88f, ri * 0.88f)}" fill="${s.main}"/>"""
            }
            else -> {  // Icon tile
                val sz = minOf(w, h) * 0.72f; val x = cx - sz / 2; val y = cy - sz / 2; val t = sz * 0.06f
                """<rect x="$x" y="$y" width="$sz" height="$sz" rx="${sz * 0.22f}" fill="$gold"/>
                   <rect x="${x + t}" y="${y + t}" width="${sz - 2 * t}" height="${sz - 2 * t}" rx="${sz * 0.19f}" fill="${s.main}"/>
                   <rect x="${x + 2 * t}" y="${y + 2 * t}" width="${sz - 4 * t}" height="${sz * 0.3f}" rx="${sz * 0.12f}" fill="${s.light}" opacity="0.6"/>"""
            }
        }
        return """<svg xmlns="http://www.w3.org/2000/svg" width="$w" height="$h"><rect width="$w" height="$h" fill="#ffffff"/>$body</svg>"""
    }
}
