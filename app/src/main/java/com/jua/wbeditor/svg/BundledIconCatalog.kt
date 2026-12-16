package com.jua.wbeditor.svg

data class BundledIcon(
    val name: String,
    val category: String,
    val paths: List<String>
)

object BundledIconCatalog {

    val icons: List<BundledIcon> = listOf(
        BundledIcon("rocket", "Launch", listOf(
            "M4.5 16.5c-1.5 1.26-2 5-2 5s3.74-.5 5-2c.71-.84.7-2.13-.09-2.91a2.18 2.18 0 0 0-2.91-.09z",
            "M12 15l-3-3a22 22 0 0 1 2-3.95A12.88 12.88 0 0 1 22 2c0 2.72-.78 7.5-6 11a22.35 22.35 0 0 1-4 2z",
            "M9 12H4s.55-3.03 2-4c1.62-1.08 5 0 5 0",
            "M12 15v5s3.03-.55 4-2c1.08-1.62 0-5 0-5"
        )),
        BundledIcon("server", "Tech", listOf(
            "M2 4a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z",
            "M2 16a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z",
            "M6 6h.01",
            "M6 18h.01"
        )),
        BundledIcon("database", "Tech", listOf(
            "M3 5a9 3 0 1 0 18 0a9 3 0 1 0 -18 0",
            "M3 5v14a9 3 0 0 0 18 0V5",
            "M3 12a9 3 0 0 0 18 0"
        )),
        BundledIcon("shield", "Security", listOf(
            "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z",
            "M9 12l2 2 4-4"
        )),
        BundledIcon("smartphone", "Devices", listOf(
            "M5 4a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2z",
            "M12 18h.01"
        )),
        BundledIcon("laptop", "Devices", listOf(
            "M4 5a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v10H4z",
            "M2 18h20l-2-3H4z"
        )),
        BundledIcon("cloud", "Tech", listOf(
            "M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9z"
        )),
        BundledIcon("cpu", "Tech", listOf(
            "M6 6h12v12H6z",
            "M9 9h6v6H9z",
            "M9 2v4", "M15 2v4", "M9 18v4", "M15 18v4",
            "M2 9h4", "M2 15h4", "M18 9h4", "M18 15h4"
        )),
        BundledIcon("code", "Tech", listOf(
            "M16 18l6-6-6-6",
            "M8 6l-6 6 6 6"
        )),
        BundledIcon("brain", "Ideas", listOf(
            "M9.5 2A2.5 2.5 0 0 1 12 4.5v15a2.5 2.5 0 0 1-4.96.44 2.5 2.5 0 0 1-2.96-3.08 3 3 0 0 1-.34-5.58 2.5 2.5 0 0 1 1.32-4.24 2.5 2.5 0 0 1 4.44-1.04z",
            "M14.5 2A2.5 2.5 0 0 0 12 4.5v15a2.5 2.5 0 0 0 4.96.44 2.5 2.5 0 0 0 2.96-3.08 3 3 0 0 0 .34-5.58 2.5 2.5 0 0 0-1.32-4.24 2.5 2.5 0 0 0-4.44-1.04z"
        )),
        BundledIcon("sparkles", "Ideas", listOf(
            "M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9z",
            "M19 3v4", "M21 5h-4", "M5 17v4", "M7 19H3"
        )),
        BundledIcon("target", "Business", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M12 6a6 6 0 1 0 0 12a6 6 0 1 0 0-12",
            "M12 10a2 2 0 1 0 0 4a2 2 0 1 0 0-4"
        )),
        BundledIcon("trophy", "Business", listOf(
            "M6 9H4.5a2.5 2.5 0 0 1 0-5H6",
            "M18 9h1.5a2.5 2.5 0 0 0 0-5H18",
            "M4 22h16",
            "M10 14.66V17c0 .55-.47.98-.97 1.21C7.85 18.75 7 20.24 7 22",
            "M14 14.66V17c0 .55.47.98.97 1.21C16.15 18.75 17 20.24 17 22",
            "M18 2H6v7a6 6 0 0 0 12 0V2z"
        )),
        BundledIcon("trending_up", "Charts", listOf(
            "M22 7l-8.5 8.5-5-5L2 17",
            "M16 7h6v6"
        )),
        BundledIcon("chart_bar", "Charts", listOf(
            "M3 3v18h18",
            "M7 16v-4",
            "M12 16V8",
            "M17 16v-6"
        )),
        BundledIcon("pie_chart", "Charts", listOf(
            "M21.21 15.89A10 10 0 1 1 8 2.83",
            "M22 12A10 10 0 0 0 12 2v10z"
        )),
        BundledIcon("users", "People", listOf(
            "M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2",
            "M9 3a4 4 0 1 0 0 8a4 4 0 1 0 0-8",
            "M22 21v-2a4 4 0 0 0-3-3.87",
            "M16 3.13a4 4 0 0 1 0 7.75"
        )),
        BundledIcon("user", "People", listOf(
            "M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2",
            "M12 3a4 4 0 1 0 0 8a4 4 0 1 0 0-8"
        )),
        BundledIcon("check", "UI", listOf(
            "M22 11.08V12a10 10 0 1 1-5.93-9.14",
            "M22 4L12 14.01l-3-3"
        )),
        BundledIcon("lock", "Security", listOf(
            "M5 11h14v10H5z",
            "M7 11V7a5 5 0 0 1 10 0v4"
        )),
        BundledIcon("key", "Security", listOf(
            "M21 2l-2 2m-7.61 7.61a5.5 5.5 0 1 1-7.778 7.778 5.5 5.5 0 0 1 7.777-7.777zm0 0L15.5 7.5m0 0l3 3L22 7l-3-3m-3.5 3.5L19 4"
        )),
        BundledIcon("globe", "Tech", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M2 12h20",
            "M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"
        )),
        BundledIcon("zap", "Launch", listOf(
            "M13 2L3 14h9l-1 8 10-12h-9l1-8z"
        )),
        BundledIcon("clock", "Time", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M12 6v6l4 2"
        )),
        BundledIcon("calendar", "Time", listOf(
            "M3 6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
            "M16 2v4", "M8 2v4", "M3 10h18"
        )),
        BundledIcon("layers", "Tech", listOf(
            "M12 2L2 7l10 5 10-5-10-5z",
            "M2 17l10 5 10-5",
            "M2 12l10 5 10-5"
        )),
        BundledIcon("mail", "Business", listOf(
            "M3 6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
            "M22 7l-8.97 5.7a1.94 1.94 0 0 1-2.06 0L2 7"
        )),
        BundledIcon("dollar", "Business", listOf(
            "M12 2v20",
            "M17 5H9.5a3.5 3.5 0 0 0 0 7h5a3.5 3.5 0 0 1 0 7H6"
        )),
        BundledIcon("lightbulb", "Ideas", listOf(
            "M15 14c.2-1 .7-1.7 1.5-2.5 1-.9 1.5-2.2 1.5-3.5A6 6 0 0 0 6 8c0 1 .2 2.2 1.5 3.5.7.7 1.3 1.5 1.5 2.5",
            "M9 18h6",
            "M10 22h4"
        )),
        BundledIcon("settings", "UI", listOf(
            "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M12 2v3", "M12 19v3", "M2 12h3", "M19 12h3",
            "M4.93 4.93l2.12 2.12", "M16.95 16.95l2.12 2.12",
            "M4.93 19.07l2.12-2.12", "M16.95 7.05l2.12-2.12"
        )),
        BundledIcon("arrow_right", "Arrows", listOf(
            "M5 12h14",
            "M12 5l7 7-7 7"
        )),
        BundledIcon("compass", "Launch", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M16.24 7.76l-2.12 6.36-6.36 2.12 2.12-6.36 6.36-2.12z"
        )),
        BundledIcon("star", "UI", listOf(
            "M12 2l3.09 6.26L22 9.27l-5 4.87 1.18 6.88L12 17.77l-6.18 3.25L7 14.14 2 9.27l6.91-1.01L12 2z"
        )),
        BundledIcon("heart", "UI", listOf(
            "M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7z"
        )),
        BundledIcon("box", "Shapes", listOf(
            "M3 3h18v18H3z"
        )),
        BundledIcon("circle", "Shapes", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20"
        )),
        BundledIcon("card", "Shapes", listOf(
            "M2 5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z"
        )),
        BundledIcon("dna", "Science", listOf(
            "M2 15c6.667-6 13.333 0 20-6",
            "M9 22c1.798-1.998 2.518-3.995 2.807-5.993",
            "M15 2c-1.798 1.998-2.518 3.995-2.807 5.993",
            "M17 6l-2.5-2.5",
            "M14 8l-1-1",
            "M7 18l2.5 2.5",
            "M3.5 14.5l.5.5",
            "M20 9l.5.5",
            "M6.5 12.5l1 1",
            "M16.5 10.5l1 1",
            "M10 16l1.5 1.5"
        )),
        BundledIcon("atom", "Science", listOf(
            "M12 12m-1 0a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
            "M20.2 20.2c2.04-2.03.02-7.36-4.5-11.9-4.54-4.52-9.87-6.54-11.9-4.5-2.04 2.03-.02 7.36 4.5 11.9 4.54 4.52 9.87 6.54 11.9 4.5z",
            "M15.7 15.7c4.52-4.54 6.54-9.87 4.5-11.9-2.03-2.04-7.36-.02-11.9 4.5-4.52 4.54-6.54 9.87-4.5 11.9 2.03 2.04 7.36.02 11.9-4.5z"
        )),
        BundledIcon("flask", "Science", listOf(
            "M10 2v7.31",
            "M14 9.3V1.99",
            "M8.5 2h7",
            "M14 9.3a6.5 6.5 0 1 1-4 0",
            "M5.52 16h12.96"
        )),
        BundledIcon("microscope", "Science", listOf(
            "M6 18h8",
            "M3 22h18",
            "M14 22a7 7 0 1 0 0-14h-1",
            "M9 14h2",
            "M9 12a2 2 0 0 1-2-2V6h6v4a2 2 0 0 1-2 2z",
            "M12 6V3a1 1 0 0 0-1-1H9a1 1 0 0 0-1 1v3"
        )),
        BundledIcon("cell", "Science", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8",
            "M7 9a1 1 0 1 0 0 2a1 1 0 1 0 0-2",
            "M16 14a1 1 0 1 0 0 2a1 1 0 1 0 0-2"
        )),
        BundledIcon("network", "Tech", listOf(
            "M12 2a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M5 16a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M19 16a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M10.5 7.5L6.5 16.5",
            "M13.5 7.5l4 9",
            "M8 19h8"
        )),
        BundledIcon("layers", "UI", listOf(
            "M12 2L2 7l10 5 10-5-10-5z",
            "M2 12l10 5 10-5",
            "M2 17l10 5 10-5"
        )),
        BundledIcon("dna", "Science", listOf(
            "M2 15c6.667-6 13.333 0 20-6",
            "M9 22c1.798-1.998 2.518-3.995 2.807-5.993",
            "M15 2c-1.798 1.998-2.518 3.995-2.807 5.993",
            "M17 6l-2.5-2.5",
            "M14 8l-1-1",
            "M7 18l2.5 2.5",
            "M3.5 14.5l.5.5",
            "M20 9l.5.5"
        )),
        BundledIcon("magnet", "Science", listOf(
            "M6 15v-6a6 6 0 0 1 12 0v6",
            "M6 15v4a2 2 0 0 0 2 2h1v-6H6z",
            "M15 15v6h1a2 2 0 0 0 2-2v-4h-3z"
        )),
        BundledIcon("compass", "Science", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M16.24 7.76l-2.12 6.36-6.36 2.12 2.12-6.36 6.36-2.12z"
        )),
        BundledIcon("settings", "UI", listOf(
            "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M12 2v3", "M12 19v3", "M2 12h3", "M19 12h3",
            "M4.93 4.93l2.12 2.12", "M16.95 16.95l2.12 2.12",
            "M4.93 19.07l2.12-2.12", "M16.95 7.05l2.12-2.12"
        )),
        BundledIcon("search", "UI", listOf(
            "M11 3a8 8 0 1 0 0 16a8 8 0 1 0 0-16",
            "M21 21l-4.35-4.35"
        )),
        BundledIcon("refresh", "UI", listOf(
            "M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8",
            "M3 3v5h5",
            "M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16",
            "M16 16h5v5"
        )),
        BundledIcon("filter", "UI", listOf(
            "M22 3H2l8 9.46V19l4 2v-8.54L22 3z"
        )),
        BundledIcon("folder", "UI", listOf(
            "M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"
        )),
        BundledIcon("file", "UI", listOf(
            "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z",
            "M14 2v6h6",
            "M8 13h8", "M8 17h6"
        )),
        BundledIcon("link", "UI", listOf(
            "M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71",
            "M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71"
        )),
        BundledIcon("bell", "UI", listOf(
            "M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9",
            "M13.73 21a2 2 0 0 1-3.46 0"
        )),
        BundledIcon("mail", "UI", listOf(
            "M4 4h16c1.1 0 2 .9 2 2v12c0 1.1-.9 2-2 2H4c-1.1 0-2-.9-2-2V6c0-1.1.9-2 2-2z",
            "M22 6l-10 7L2 6"
        )),
        BundledIcon("play", "Media", listOf(
            "M5 3l14 9-14 9V3z"
        )),
        BundledIcon("mic", "Media", listOf(
            "M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z",
            "M19 10v2a7 7 0 0 1-14 0v-2",
            "M12 19v4", "M8 23h8"
        )),
        BundledIcon("book", "Ideas", listOf(
            "M4 19.5A2.5 2.5 0 0 1 6.5 17H20",
            "M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z"
        )),
        BundledIcon("lightbulb", "Ideas", listOf(
            "M9 18h6", "M10 22h4",
            "M15.09 14c.18-.98.65-1.74 1.41-2.5A4.65 4.65 0 0 0 18 8 6 6 0 0 0 6 8c0 1 .23 2.23 1.5 3.5A4.61 4.61 0 0 1 8.91 14"
        )),
        BundledIcon("sun", "Nature", listOf(
            "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8",
            "M12 2v2", "M12 20v2", "M4.93 4.93l1.41 1.41", "M17.66 17.66l1.41 1.41",
            "M2 12h2", "M20 12h2", "M6.34 17.66l-1.41 1.41", "M19.07 4.93l-1.41 1.41"
        )),
        BundledIcon("moon", "Nature", listOf(
            "M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"
        )),
        BundledIcon("flame", "Energy", listOf(
            "M8.5 14.5A2.5 2.5 0 0 0 11 12c0-1.38-.5-2-1-3-1.072-2.143-.224-4.054 2-6 .5 2.5 2 4.9 4 6.5 2 1.6 3 3.5 3 5.5a7 7 0 1 1-14 0c0-1.153.433-2.294 1-3a2.5 2.5 0 0 0 2.5 2.5z"
        )),
        BundledIcon("battery", "Energy", listOf(
            "M2 7h16a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H2a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z",
            "M22 11v2", "M6 10v4", "M10 10v4"
        )),
        BundledIcon("dollar", "Business", listOf(
            "M12 1v22",
            "M17 5H9.5a3.5 3.5 0 0 0 0 7h5a3.5 3.5 0 0 1 0 7H6"
        )),
        BundledIcon("building", "Business", listOf(
            "M3 21h18",
            "M5 21V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16",
            "M9 7h2", "M13 7h2", "M9 11h2", "M13 11h2", "M9 15h2", "M13 15h2"
        ))
    )

    private val byName: Map<String, BundledIcon> = icons.associateBy { it.name.lowercase() }

    val iconNames: List<String> = icons.map { it.name }

    val categories: List<String> = icons.map { it.category }.distinct()

    fun find(name: String): BundledIcon? = byName[name.lowercase()]
}
