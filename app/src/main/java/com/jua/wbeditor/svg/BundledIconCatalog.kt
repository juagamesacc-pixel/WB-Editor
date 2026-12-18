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
            "M7 2c0 5 10 5 10 10s-10 5-10 10",
            "M17 2c0 5-10 5-10 10s10 5 10 10",
            "M8.5 5h7",
            "M10 8h4",
            "M10 16h4",
            "M8.5 19h7"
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
        BundledIcon("magnet", "Science", listOf(
            "M6 15v-6a6 6 0 0 1 12 0v6",
            "M6 15v4a2 2 0 0 0 2 2h1v-6H6z",
            "M15 15v6h1a2 2 0 0 0 2-2v-4h-3z"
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
        BundledIcon("play", "Media", listOf(
            "M5 3l14 9-14 9V3z"
        )),
        BundledIcon("mic", "Media", listOf(
            "M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z",
            "M19 10v2a7 7 0 0 1-14 0v-2",
            "M12 19v4", "M8 23h8"
        )),
        BundledIcon("book", "Education", listOf(
            "M4 19.5A2.5 2.5 0 0 1 6.5 17H20",
            "M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z"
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
        BundledIcon("building", "Business", listOf(
            "M3 21h18",
            "M5 21V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16",
            "M9 7h2", "M13 7h2", "M9 11h2", "M13 11h2", "M9 15h2", "M13 15h2"
        )),
        // Nature, Weather & Animals
        BundledIcon("tree", "Nature", listOf(
            "M12 22v-6",
            "M12 3l-6 7h4l-5 6h14l-5-6h4z"
        )),
        BundledIcon("leaf", "Nature", listOf(
            "M11 20A7 7 0 0 1 9.8 6.1C15.5 5 17 4.5 19 2c1 2 2 4.2 2 8 0 5.5-4.8 10-10 10z",
            "M2 21c0-3 1.85-5.36 5.08-6C9.5 14.52 12 13 13 12"
        )),
        BundledIcon("flower", "Nature", listOf(
            "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M12 2a3 3 0 0 1 3 3c0 1.5-1 2.5-3 4-2-1.5-3-2.5-3-4a3 3 0 0 1 3-3z",
            "M12 22a3 3 0 0 1-3-3c0-1.5 1-2.5 3-4 2 1.5 3 2.5 3 4a3 3 0 0 1-3 3z",
            "M2 12a3 3 0 0 1 3-3c1.5 0 2.5 1 4 3-1.5 2-2.5 3-4 3a3 3 0 0 1-3-3z",
            "M22 12a3 3 0 0 1-3 3c-1.5 0-2.5-1-4-3 1.5-2 2.5-3 4-3a3 3 0 0 1 3 3z"
        )),
        BundledIcon("cloud_rain", "Nature", listOf(
            "M17.5 15H9a6 6 0 1 1 6-6h2.5a4 4 0 0 1 0 6z",
            "M8 19v2", "M12 18v3", "M16 19v2"
        )),
        BundledIcon("snow", "Nature", listOf(
            "M12 2v20", "M2 12h20", "M4.93 4.93l14.14 14.14", "M19.07 4.93L4.93 19.07"
        )),
        BundledIcon("wind", "Nature", listOf(
            "M17.7 7.7a2.5 2.5 0 1 1 1.8 4.3H2",
            "M9.6 4.6A2 2 0 1 1 11 8H2",
            "M12.6 19.4A2 2 0 1 0 14 16H2"
        )),
        BundledIcon("water_drop", "Nature", listOf(
            "M12 2.7l5.66 5.66a8 8 0 1 1-11.32 0z"
        )),
        BundledIcon("mountain", "Nature", listOf(
            "M8 3l4 8 5-5 5 15H2z"
        )),
        BundledIcon("bird", "Nature", listOf(
            "M16 7h.01",
            "M3.4 18H12a8 8 0 0 0 8-8V7a4 4 0 0 0-7.28-2.3L2 20",
            "M20 7l2 .5-2 .5",
            "M10 18v3", "M14 17.75V21"
        )),
        BundledIcon("fish", "Nature", listOf(
            "M6.5 12c.94-3.46 4.94-6 8.5-6 3.56 0 6.06 2.54 7 6-.94 3.46-3.44 6-7 6-3.56 0-7.56-2.54-8.5-6z",
            "M18 12v.01",
            "M6.5 12L2 8v8z"
        )),
        BundledIcon("paw", "Nature", listOf(
            "M11 4a2 2 0 1 0 0 4a2 2 0 1 0 0-4",
            "M5 8a2 2 0 1 0 0 4a2 2 0 1 0 0-4",
            "M17 8a2 2 0 1 0 0 4a2 2 0 1 0 0-4",
            "M9 14c-2.5 0-4 2-4 4a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2c0-2-1.5-4-4-4z"
        )),
        // Transport
        BundledIcon("car", "Transport", listOf(
            "M5 17H3v-5l2-5h14l2 5v5h-2",
            "M5 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0",
            "M15 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0",
            "M9 17h6", "M4 12h16"
        )),
        BundledIcon("bus", "Transport", listOf(
            "M4 6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v11H4z",
            "M4 11h16", "M6 17v2", "M18 17v2", "M7 14h.01", "M17 14h.01"
        )),
        BundledIcon("plane", "Transport", listOf(
            "M17.8 19.2L16 11l3.5-3.5C21 6 21.5 4 21 3c-1-.5-3 0-4.5 1.5L13 8 4.8 6.2c-.5-.1-.9.1-1.1.5l-.3.5c-.2.5-.1 1 .3 1.3L9 12l-2 3H4l-1 1 3 2 2 3 1-1v-3l3-2 3.5 5.3c.3.4.8.5 1.3.3l.5-.2c.4-.3.6-.7.5-1.2z"
        )),
        BundledIcon("train", "Transport", listOf(
            "M6 3h12a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
            "M4 11h16", "M12 3v8", "M8 19l-2 3", "M16 19l2 3", "M8 14h.01", "M16 14h.01"
        )),
        BundledIcon("boat", "Transport", listOf(
            "M12 2v13", "M12 2l7 10h-7",
            "M2 17l2 4h16l2-4z"
        )),
        BundledIcon("bicycle", "Transport", listOf(
            "M5.5 17a3.5 3.5 0 1 0 0-7a3.5 3.5 0 1 0 0 7",
            "M18.5 17a3.5 3.5 0 1 0 0-7a3.5 3.5 0 1 0 0 7",
            "M12 17V9l-4 4h6l3-6h-3"
        )),
        BundledIcon("truck", "Transport", listOf(
            "M1 3h15v13H1z",
            "M16 8h4l3 3v5h-7z",
            "M5.5 18.5a2.5 2.5 0 1 0 0-5a2.5 2.5 0 1 0 0 5",
            "M18.5 18.5a2.5 2.5 0 1 0 0-5a2.5 2.5 0 1 0 0 5"
        )),
        // Home, Everyday & Food
        BundledIcon("home", "Objects", listOf(
            "M3 9l9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
            "M9 22V12h6v10"
        )),
        BundledIcon("lamp", "Objects", listOf(
            "M8 2h8l4 10H4z",
            "M12 12v8", "M8 20h8"
        )),
        BundledIcon("chair", "Objects", listOf(
            "M6 3v10h12V3",
            "M6 13v8", "M18 13v8", "M6 17h12"
        )),
        BundledIcon("coffee", "Objects", listOf(
            "M17 8h1a4 4 0 1 1 0 8h-1",
            "M3 8h14v9a4 4 0 0 1-4 4H7a4 4 0 0 1-4-4z",
            "M6 2v3", "M10 2v3", "M14 2v3"
        )),
        BundledIcon("apple", "Objects", listOf(
            "M12 20.94c1.5 0 2.75 1.06 4 1.06 3 0 6-8 6-12.22A4.91 4.91 0 0 0 17 5c-2.22 0-4 1.44-5 2-1-.56-2.78-2-5-2a4.9 4.9 0 0 0-5 4.78C2 14 5 22 8 22c1.25 0 2.5-1.06 4-1.06z",
            "M12 7c0-2.5 1.5-4.5 3-5"
        )),
        BundledIcon("gift", "Objects", listOf(
            "M20 12v10H4V12",
            "M2 7h20v5H2z",
            "M12 22V7",
            "M12 7H7.5a2.5 2.5 0 0 1 0-5C11 2 12 7 12 7z",
            "M12 7h4.5a2.5 2.5 0 0 0 0-5C13 2 12 7 12 7z"
        )),
        BundledIcon("backpack", "Education", listOf(
            "M4 10a4 4 0 0 1 4-4h8a4 4 0 0 1 4 4v10a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2z",
            "M9 6V4a3 3 0 0 1 6 0v2",
            "M8 14h8", "M8 18h8"
        )),
        BundledIcon("phone", "Objects", listOf(
            "M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72 12.84 12.84 0 0 0 .7 2.81 2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7A2 2 0 0 1 22 16.92z"
        )),
        BundledIcon("scissors", "Science", listOf(
            "M6 3a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M6 15a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M20 4L8.12 15.88",
            "M14.47 14.48L20 20",
            "M8.12 8.12L12 12"
        )),
        BundledIcon("pencil", "Education", listOf(
            "M17 3a2.83 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5z",
            "M15 5l4 4"
        )),
        BundledIcon("wrench", "Objects", listOf(
            "M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z"
        )),
        BundledIcon("hammer", "Objects", listOf(
            "M15 12l-8.5 8.5c-.83.83-2.17.83-3 0s-.83-2.17 0-3L12 9",
            "M17.64 15L22 10.64 13.36 2 9 6.36z"
        )),
        // Education
        BundledIcon("graduation_cap", "Education", listOf(
            "M22 10v6",
            "M2 10l10-5 10 5-10 5z",
            "M6 12v5c3 3 9 3 12 0v-5"
        )),
        BundledIcon("blackboard", "Education", listOf(
            "M3 4h18v12H3z",
            "M7 20l5-4 5 4",
            "M7 9h6", "M7 12h10"
        )),
        BundledIcon("notebook", "Education", listOf(
            "M4 2h14a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H4z",
            "M2 6h4", "M2 10h4", "M2 14h4", "M2 18h4",
            "M9 8h7", "M9 12h7"
        )),
        BundledIcon("ruler", "Education", listOf(
            "M21.3 15.3a2.4 2.4 0 0 1 0 3.4l-2.6 2.6a2.4 2.4 0 0 1-3.4 0L2.7 8.7a2.4 2.4 0 0 1 0-3.4l2.6-2.6a2.4 2.4 0 0 1 3.4 0z",
            "M7.5 10.5l2-2", "M10.5 13.5l2-2", "M13.5 16.5l2-2"
        )),
        BundledIcon("calculator", "Education", listOf(
            "M4 2h16v20H4z",
            "M8 6h8", "M8 10h2", "M12 10h2", "M16 10h0.01",
            "M8 14h2", "M12 14h2", "M16 14h0.01",
            "M8 18h2", "M12 18h4"
        )),
        BundledIcon("award", "Education", listOf(
            "M12 2a6 6 0 1 0 0 12a6 6 0 1 0 0-12",
            "M8.21 13.89L7 23l5-3 5 3-1.21-9.12"
        )),
        // Health & Body
        BundledIcon("stethoscope", "Health", listOf(
            "M4.8 2.3A.3.3 0 1 0 5 2H4a2 2 0 0 0-2 2v5a6 6 0 0 0 6 6 6 6 0 0 0 6-6V4a2 2 0 0 0-2-2h-1a.2.2 0 1 0 .3.3",
            "M8 15v1a6 6 0 0 0 6 6 6 6 0 0 0 6-6v-4",
            "M20 10a2 2 0 1 0 0 4a2 2 0 1 0 0-4"
        )),
        BundledIcon("pill", "Health", listOf(
            "M10.5 20.5l10-10a4.95 4.95 0 1 0-7-7l-10 10a4.95 4.95 0 1 0 7 7z",
            "M8.5 8.5l7 7"
        )),
        BundledIcon("syringe", "Health", listOf(
            "M18 2l4 4", "M17 7l3-3",
            "M19 9L8.7 19.3c-1 1-2.5 1-3.4 0l-.6-.6c-1-1-1-2.5 0-3.4L15 5",
            "M9 11l4 4", "M5 19l-3 3", "M14 4l6 6"
        )),
        BundledIcon("tooth", "Health", listOf(
            "M7 4c-2 0-4 2-4 5 0 4 2 11 4 11 1.5 0 2-4 5-4s3.5 4 5 4c2 0 4-7 4-11 0-3-2-5-4-5-2 0-3.5 1-5 1S9 4 7 4z"
        )),
        BundledIcon("eye", "Health", listOf(
            "M2 12s3-7 10-7 10 7 10 7-3 7-10 7-10-7-10-7z",
            "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6"
        )),
        BundledIcon("bone", "Health", listOf(
            "M17 10c.7-.7 1.69 0 2.5 0a2.5 2.5 0 1 0 0-5 .5.5 0 0 1-.5-.5 2.5 2.5 0 1 0-5 0c0 .81.7 1.8 0 2.5l-7 7c-.7.7-1.69 0-2.5 0a2.5 2.5 0 0 0 0 5c.28 0 .5.22.5.5a2.5 2.5 0 1 0 5 0c0-.81-.7-1.8 0-2.5z"
        )),
        BundledIcon("thermometer", "Health", listOf(
            "M14 14.76V3.5a2.5 2.5 0 0 0-5 0v11.26a4.5 4.5 0 1 0 5 0z"
        )),
        BundledIcon("activity", "Health", listOf(
            "M22 12h-4l-3 9L9 3l-3 9H2"
        )),
        // Music, Media & Communication
        BundledIcon("music_note", "Media", listOf(
            "M9 18V5l12-2v13",
            "M6 15a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M18 13a3 3 0 1 0 0 6a3 3 0 1 0 0-6"
        )),
        BundledIcon("camera", "Media", listOf(
            "M23 19a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4l2-3h6l2 3h4a2 2 0 0 1 2 2z",
            "M12 9a4 4 0 1 0 0 8a4 4 0 1 0 0-8"
        )),
        BundledIcon("video", "Media", listOf(
            "M23 7l-7 5 7 5V7z",
            "M1 5h15a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H1z"
        )),
        BundledIcon("headphones", "Media", listOf(
            "M3 18v-6a9 9 0 0 1 18 0v6",
            "M21 19a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3z",
            "M3 19a2 2 0 0 0 2 2h1a2 2 0 0 0 2-2v-3a2 2 0 0 0-2-2H3z"
        )),
        BundledIcon("speaker", "Media", listOf(
            "M11 5L6 9H2v6h4l5 4V5z",
            "M15.54 8.46a5 5 0 0 1 0 7.07",
            "M19.07 4.93a10 10 0 0 1 0 14.14"
        )),
        BundledIcon("megaphone", "Media", listOf(
            "M3 11l18-5v12L3 14v-3z",
            "M11.6 16.8a3 3 0 1 1-5.8-1.6"
        )),
        BundledIcon("message_circle", "Media", listOf(
            "M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5z"
        )),
        BundledIcon("quote", "Media", listOf(
            "M3 21c3 0 7-1 7-8V5c0-1.25-.756-2.017-2-2H4c-1.25 0-2 .75-2 1.972V11c0 1.25.75 2 2 2 1 0 1 0 1 1v1c0 1-1 2-2 2s-1 .008-1 1.031V20c0 1 0 1 1 1z",
            "M15 21c3 0 7-1 7-8V5c0-1.25-.757-2.017-2-2h-4c-1.25 0-2 .75-2 1.972V11c0 1.25.75 2 2 2h.75c0 2.25.25 4-2.75 4v3c0 1 0 1 1 1z"
        )),
        // Sports & Hobbies
        BundledIcon("medal", "Sports", listOf(
            "M7.21 15L2.66 7.14a2 2 0 0 1 .13-2.2L4.4 2.8A2 2 0 0 1 6 2h12a2 2 0 0 1 1.6.8l1.6 2.14a2 2 0 0 1 .14 2.2L16.79 15",
            "M12 12a5 5 0 1 0 0 10a5 5 0 1 0 0-10"
        )),
        BundledIcon("basketball", "Sports", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M2 12h20", "M12 2v20",
            "M4.93 4.93a10 10 0 0 1 0 14.14",
            "M19.07 4.93a10 10 0 0 0 0 14.14"
        )),
        BundledIcon("guitar", "Sports", listOf(
            "M11.9 12.1L19 5l2 2-7.1 7.1",
            "M9 11a4 4 0 0 0-4 4 4 4 0 0 0 4 4 5 5 0 0 0 5-5 4 4 0 0 0-5-3z"
        )),
        BundledIcon("gamepad", "Sports", listOf(
            "M6 11h4", "M8 9v4", "M15 12h.01", "M18 10h.01",
            "M17.32 5H6.68a4 4 0 0 0-3.978 3.59c-.006.052-.01.101-.017.152C2.604 9.416 2 14.456 2 16a3 3 0 0 0 3 3c1 0 1.5-.5 2-1l1.414-1.414A2 2 0 0 1 9.828 16h4.344a2 2 0 0 1 1.414.586L17 18c.5.5 1 1 2 1a3 3 0 0 0 3-3c0-1.545-.604-6.584-.685-7.258-.007-.05-.011-.1-.017-.151A4 4 0 0 0 17.32 5z"
        )),
        BundledIcon("palette", "Sports", listOf(
            "M12 2a10 10 0 0 0 0 20 2 2 0 0 0 2-2v-1a2 2 0 0 1 2-2h1.5a4.5 4.5 0 0 0 0-9A10 10 0 0 0 12 2z",
            "M8 10h.01", "M12 7h.01", "M16 10h.01", "M9 15h.01"
        )),
        // Arrows & Pointers
        BundledIcon("arrow_left", "Arrows", listOf(
            "M19 12H5", "M12 19l-7-7 7-7"
        )),
        BundledIcon("arrow_up", "Arrows", listOf(
            "M12 19V5", "M5 12l7-7 7 7"
        )),
        BundledIcon("arrow_down", "Arrows", listOf(
            "M12 5v14", "M19 12l-7 7-7-7"
        )),
        BundledIcon("arrow_up_right", "Arrows", listOf(
            "M7 17L17 7", "M7 7h10v10"
        )),
        BundledIcon("arrows_both", "Arrows", listOf(
            "M4 12h16", "M8 8l-4 4 4 4", "M16 8l4 4-4 4"
        )),
        BundledIcon("undo", "Arrows", listOf(
            "M3 7v6h6",
            "M21 17a9 9 0 0 0-9-9 9 9 0 0 0-6 2.3L3 13"
        )),
        BundledIcon("redo", "Arrows", listOf(
            "M21 7v6h-6",
            "M3 17a9 9 0 0 1 9-9 9 9 0 0 1 6 2.3l3 2.7"
        )),
        BundledIcon("repeat", "Arrows", listOf(
            "M17 1l4 4-4 4", "M3 11V9a4 4 0 0 1 4-4h14",
            "M7 23l-4-4 4-4", "M21 13v2a4 4 0 0 1-4 4H3"
        )),
        BundledIcon("corner_down_right", "Arrows", listOf(
            "M15 10l5 5-5 5",
            "M4 4v7a4 4 0 0 0 4 4h12"
        )),
        // People, Characters & Expressions
        BundledIcon("smile", "People", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M8 14s1.5 2 4 2 4-2 4-2",
            "M9 9h.01", "M15 9h.01"
        )),
        BundledIcon("frown", "People", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M16 16s-1.5-2-4-2-4 2-4 2",
            "M9 9h.01", "M15 9h.01"
        )),
        BundledIcon("meh", "People", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M8 15h8", "M9 9h.01", "M15 9h.01"
        )),
        BundledIcon("thumbs_up", "People", listOf(
            "M7 10v12",
            "M15 5.88L14 10h5.83a2 2 0 0 1 1.92 2.56l-2.33 8A2 2 0 0 1 17.5 22H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h2.76a2 2 0 0 0 1.79-1.11L12 2a3.13 3.13 0 0 1 3 3.88z"
        )),
        BundledIcon("person_standing", "People", listOf(
            "M12 4a2 2 0 1 0 0 4a2 2 0 1 0 0-4",
            "M7 10h10", "M12 10v6", "M9 22l3-6 3 6"
        )),
        BundledIcon("doctor", "People", listOf(
            "M12 3a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M5 21v-2a5 5 0 0 1 5-5h4a5 5 0 0 1 5 5v2",
            "M12 14v5", "M9.5 16.5h5"
        )),
        BundledIcon("teacher", "People", listOf(
            "M8 4a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M3 20v-2a4 4 0 0 1 4-4h2a4 4 0 0 1 4 4v2",
            "M14 5h8v8h-8z", "M11 12l5-3"
        )),
        BundledIcon("engineer", "People", listOf(
            "M7 10a5 5 0 0 1 10 0",
            "M5 10h14", "M12 5v5",
            "M8 10a4 4 0 0 0 8 0",
            "M5 21v-2a5 5 0 0 1 5-5h4a5 5 0 0 1 5 5v2"
        )),
        // Science, Biology, Math & Space
        BundledIcon("test_tube", "Science", listOf(
            "M9 2h6", "M10 2v14a2 2 0 0 0 4 0V2",
            "M10 12h4"
        )),
        BundledIcon("molecule", "Science", listOf(
            "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6",
            "M5 4a2 2 0 1 0 0 4a2 2 0 1 0 0-4",
            "M19 4a2 2 0 1 0 0 4a2 2 0 1 0 0-4",
            "M19 16a2 2 0 1 0 0 4a2 2 0 1 0 0-4",
            "M6.5 7.5l3.5 3", "M17.5 7.5l-3.5 3", "M17.5 16.5l-3.5-3"
        )),
        BundledIcon("telescope", "Science", listOf(
            "M10.5 7.5L21 3l-2 6-10.5 4.5z",
            "M4 11l4.5-2 2 4.5L6 15.5z",
            "M12 13v8", "M8 21l4-6 4 6"
        )),
        BundledIcon("planet", "Science", listOf(
            "M12 6a6 6 0 1 0 0 12a6 6 0 1 0 0-12",
            "M3 16c2.5 2 15.5-5 18-8"
        )),
        BundledIcon("virus", "Science", listOf(
            "M12 6a6 6 0 1 0 0 12a6 6 0 1 0 0-12",
            "M12 2v4", "M12 18v4", "M2 12h4", "M18 12h4",
            "M4.93 4.93l2.83 2.83", "M16.24 16.24l2.83 2.83",
            "M4.93 19.07l2.83-2.83", "M16.24 7.76l2.83-2.83"
        )),
        BundledIcon("chromosome", "Science", listOf(
            "M6 3c2 4 2 14 0 18",
            "M18 3c-2 4-2 14 0 18",
            "M7 12h10"
        )),
        BundledIcon("sigma", "Science", listOf(
            "M18 4H6l6 8-6 8h12"
        )),
        BundledIcon("infinity", "Science", listOf(
            "M18.178 8c5.096 0 5.096 8 0 8-5.095 0-7.133-8-12.739-8-4.585 0-4.585 8 0 8 5.606 0 7.644-8 12.74-8z"
        )),
        // Biology: Organelles, Anatomy & Microbes
        BundledIcon("mitochondria", "Science", listOf(
            "M3 12c0-4 4-6 9-6s9 2 9 6-4 6-9 6-9-2-9-6z",
            "M6 12c1.5-2 2.5 2 4 0s2.5 2 4 0 2.5 2 4 0"
        )),
        BundledIcon("nucleus", "Science", listOf(
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20",
            "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8",
            "M6 6l1.5 1.5", "M16.5 16.5L18 18"
        )),
        BundledIcon("chloroplast", "Science", listOf(
            "M3 12c0-4.5 4-7 9-7s9 2.5 9 7-4 7-9 7-9-2.5-9-7z",
            "M7 10h4", "M7 14h4", "M13 10h4", "M13 14h4", "M11 12h2"
        )),
        BundledIcon("bacteria", "Science", listOf(
            "M6 9a3 3 0 0 1 3-3h6a3 3 0 0 1 0 6H9a3 3 0 0 1-3-3z",
            "M6 9c-2 0-3 1-4 0", "M6 11c-2 1-3 2-4 1",
            "M9 9h.01", "M14 9h.01"
        )),
        BundledIcon("neuron", "Science", listOf(
            "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8",
            "M12 8V3", "M9 9L5 5", "M15 9l4-4", "M8 12H3",
            "M16 12h5", "M19 10l2 2-2 2"
        )),
        BundledIcon("heart_anatomical", "Health", listOf(
            "M12 21c-4-2-7-6-7-10a4 4 0 0 1 7-2.5A4 4 0 0 1 19 11c0 4-3 8-7 10z",
            "M12 4v5", "M15 3v4"
        )),
        BundledIcon("lungs", "Health", listOf(
            "M12 3v7",
            "M12 10L8 12", "M12 10l4 2",
            "M8 8c-3 0-5 3-5 8 0 3 2 5 4 5s3-1 3-4V10",
            "M16 8c3 0 5 3 5 8 0 3-2 5-4 5s-3-1-3-4V10"
        )),
        BundledIcon("kidney", "Health", listOf(
            "M9 4c-4 0-6 4-6 8s2 8 6 8c2 0 3-2 3-4 0-1.5-1-2.5-1-4s1-2.5 1-4c0-2-1-4-3-4z",
            "M12 12h5v7"
        )),
        BundledIcon("biohazard", "Science", listOf(
            "M12 10a2 2 0 1 0 0 4a2 2 0 1 0 0-4",
            "M12 3a4 4 0 0 1 3.5 6", "M5.2 16a4 4 0 0 1 3.8-6", "M18.8 16a4 4 0 0 1-3.8-6"
        )),
        BundledIcon("sprout", "Nature", listOf(
            "M12 22V10",
            "M12 14c-4 0-7-3-7-7 4 0 7 3 7 7z",
            "M12 11c4 0 7-3 7-7-4 0-7 3-7 7z"
        )),
        // Chemistry: Lab Apparatus & Safety
        BundledIcon("beaker", "Science", listOf(
            "M6 3h12", "M7 3v15a2 2 0 0 0 2 2h6a2 2 0 0 0 2-2V3",
            "M7 13h10"
        )),
        BundledIcon("bunsen_burner", "Science", listOf(
            "M7 21h10", "M12 21v-9", "M9 12h6",
            "M12 3c2 2.5 3 4.5 3 6a3 3 0 0 1-6 0c0-1.5 1-3.5 3-6z"
        )),
        BundledIcon("pipette", "Science", listOf(
            "M18 2l4 4-3 3-4-4z",
            "M15 5L5 15l-2 6 6-2 10-10"
        )),
        BundledIcon("petri_dish", "Science", listOf(
            "M12 6a9 4 0 1 0 0 8a9 4 0 1 0 0-8",
            "M3 10v4c0 2.2 4 4 9 4s9-1.8 9-4v-4"
        )),
        BundledIcon("balance", "Science", listOf(
            "M12 3v18", "M7 21h10", "M4 7h16",
            "M4 7l-2 7h4z", "M20 7l-2 7h4z"
        )),
        BundledIcon("radiation", "Science", listOf(
            "M12 10a2 2 0 1 0 0 4a2 2 0 1 0 0-4",
            "M12 2v5", "M4.5 17.5l4-3", "M19.5 17.5l-4-3",
            "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20"
        )),
        BundledIcon("hazard", "Science", listOf(
            "M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z",
            "M12 9v4", "M12 17h.01"
        )),
        BundledIcon("goggles", "Science", listOf(
            "M3 10h18v4a3 3 0 0 1-3 3h-3l-3-3-3 3H6a3 3 0 0 1-3-3z"
        )),
        // Maths
        BundledIcon("protractor", "Education", listOf(
            "M3 18h18", "M3 18a9 9 0 0 1 18 0",
            "M12 9v3", "M7.5 11.5l1.5 2", "M16.5 11.5l-1.5 2"
        )),
        BundledIcon("geometry_compass", "Education", listOf(
            "M12 3v3", "M12 6l-6 15", "M12 6l6 15",
            "M7 15a8 8 0 0 0 10 0"
        )),
        BundledIcon("dice", "Education", listOf(
            "M4 4h16v16H4z",
            "M8 8h.01", "M16 8h.01", "M12 12h.01", "M8 16h.01", "M16 16h.01"
        )),
        BundledIcon("pi", "Education", listOf(
            "M4 7h16", "M9 7v11", "M15 7v9a2 2 0 0 0 2 2"
        )),
        // Physics: Mechanics, Electricity, Optics & Space
        BundledIcon("spring", "Science", listOf(
            "M12 2v3", "M12 19v3",
            "M8 5h8l-8 3.5h8l-8 3.5h8l-8 3.5h8l-4 3.5"
        )),
        BundledIcon("pulley", "Science", listOf(
            "M12 2v5",
            "M12 7a5 5 0 1 0 0 10a5 5 0 1 0 0-10",
            "M7 12v9", "M17 12v9"
        )),
        BundledIcon("pendulum", "Science", listOf(
            "M4 3h16", "M12 3l5 13",
            "M17 16a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0-5"
        )),
        BundledIcon("gear", "Science", listOf(
            "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8",
            "M12 2v3", "M12 19v3", "M2 12h3", "M19 12h3",
            "M4.9 4.9l2.1 2.1", "M17 17l2.1 2.1", "M4.9 19.1L7 17", "M17 7l2.1-2.1"
        )),
        BundledIcon("resistor", "Tech", listOf(
            "M2 12h4l2-5 3 10 3-10 3 10 2-5h3"
        )),
        BundledIcon("capacitor", "Tech", listOf(
            "M2 12h8", "M10 5v14", "M14 5v14", "M14 12h8"
        )),
        BundledIcon("diode", "Tech", listOf(
            "M2 12h7", "M9 6l7 6-7 6z", "M16 6v12", "M16 12h6"
        )),
        BundledIcon("prism", "Science", listOf(
            "M12 4L3 20h18z",
            "M2 13l7-1", "M15 11l7-3", "M15 13l7 2"
        )),
        BundledIcon("lens", "Science", listOf(
            "M12 3c4 4 4 14 0 18-4-4-4-14 0-18z",
            "M3 12h18"
        )),
        BundledIcon("satellite", "Science", listOf(
            "M9 9l6 6", "M11 7l6 6-4 4-6-6z",
            "M3 7l4-4 4 4-4 4z", "M13 17l4-4 4 4-4 4z"
        )),
        BundledIcon("astronaut", "Science", listOf(
            "M12 3a5 5 0 1 0 0 10a5 5 0 1 0 0-10",
            "M9 7h6", "M6 21v-3a6 6 0 0 1 12 0v3"
        )),
        BundledIcon("stopwatch", "Time", listOf(
            "M10 2h4", "M12 14l3-3",
            "M12 6a8 8 0 1 0 0 16a8 8 0 1 0 0-16"
        ))
    )

    private val byName: Map<String, BundledIcon> = icons.associateBy { it.name.lowercase() }

    private val customIcons = java.util.concurrent.ConcurrentHashMap<String, BundledIcon>()

    fun registerCustomIcon(icon: BundledIcon) {
        customIcons[icon.name.lowercase()] = icon
    }

    fun unregisterCustomIcon(name: String) {
        customIcons.remove(name.lowercase())
    }

    fun clearCustomIcons() {
        customIcons.clear()
    }

    fun customIconsList(): List<BundledIcon> = customIcons.values.sortedBy { it.name }

    fun allIcons(): List<BundledIcon> = icons + customIconsList()

    val iconNames: List<String>
        get() = allIcons().map { it.name }.distinct()

    val categories: List<String>
        get() = allIcons().map { it.category }.distinct()

    fun find(name: String): BundledIcon? {
        val key = name.lowercase()
        return customIcons[key] ?: byName[key]
    }
}
