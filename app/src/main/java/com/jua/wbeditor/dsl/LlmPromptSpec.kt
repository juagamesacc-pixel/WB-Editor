package com.jua.wbeditor.dsl

data class StarterTemplate(
    val id: String,
    val title: String,
    val subtitle: String,
    val aspectLabel: String,
    val aspectRatio: String,
    val script: String
)

object LlmPromptSpec {

    /**
     * Ultra-compact ~25-line LLM prompt spec so any AI model generates valid ScribeForge scripts
     * cleanly without needing massive token context.
     */
    fun buildCompactSpec(availableIcons: List<String>, importedSvgs: List<String>): String {
        val iconList = availableIcons.take(28).joinToString(", ")
        val customList = if (importedSvgs.isEmpty()) "none" else importedSvgs.joinToString(", ")
        return """
Create a ScribeForge (*.sf) whiteboard+infographic video script.
Rules: 2-space indent under @scene; sequential by default; +0.3s overlaps previous start; @2.0s is absolute scene time; #id:name tags elements for callout/connect/camera.

Headers:
@canvas 1920x1080   # or 1080x1920 (9:16), 1080x1080 (1:1)
@fps 30
@theme whiteboard_modern   # whiteboard_modern | warm_paper | dark_slate
@hand marker               # marker | stylus | none
@font sans                 # sans | serif | mono | hand | condensed

Scene & Commands:
@scene intro | bg:#FAFAFA | music:"track.mp3"
  #id:hero draw icon:rocket "Launch" at (380, 540) scale:1.3 in 1.2s color:#3B5BDB
  +0.3s #id:bars chart bar [Q1:20, Q2:48, Q3:85] title:"Growth" at (1220, 540) size:(760, 460) in 1.4s
  callout "4.2x!" to bars.item[2] color:#E03131 in 0.6s
  connect hero to bars color:#475569 dashed:true in 0.6s
  counter 0 to 85 "Growth" at (420, 820) suffix:"%" in 1.1s
  text "Headline" at (960, 140) size:64 style:write in 0.8s
  row gap:40 margin:140
    draw icon:server "API"
    draw icon:database "Data"
  camera zoom:1.25 to bars.item[2] in 0.8s ease:cubic_out
  sfx chime
  wait 0.5s
  transition push_left in 0.5s   # wipe_left | wipe_right | push_left | push_right | fade | zoom_out

# Universal Overrides (can be placed at bottom of script to set fixed values or min..max bounds):
override icon_scale:0.5..2.0 font_size:24..96 speed:0.4..2.5 move:0.5..1.5 zoom:0.7..2.2

Charts: bar, hbar, donut, pie, line, area, table
SFX: whoosh, pop, chime, tick, scribble, swipe, erase, none
Icons: $iconList
Imported SVGs/Images (svg:"name" or img:"name"): $customList
MCP Workflow: 1) Follow syntax/icons above -> 2) Call get_overlaps / check overlaps[].culpritSegments -> 3) Adjust at (x,y), scale:/size:, or erase to clear overlaps -> 4) Use 'override ...' at end for global size/speed/motion limits -> 5) Call render_screenshot(showOpBounds:true) before export.
Output ONLY the raw script inside a code block.
""".trimIndent()
    }

    val starterTemplates: List<StarterTemplate> = listOf(
        StarterTemplate(
            id = "tpl_saas_growth",
            title = "SaaS Growth Story",
            subtitle = "Rocket launch, animated bar chart, callout & zoom",
            aspectLabel = "16:9",
            aspectRatio = "16:9",
            script = """
@canvas 1920x1080
@fps 30
@theme whiteboard_modern
@hand marker

@scene q3_growth | bg:#FAFAFA | voice:"Retention quadrupled after our mobile rewrite."
  text "Q3 Mobile Impact" at (960, 130) size:68 color:#141820 style:highlight in 0.8s
  #id:hero draw icon:rocket "v2.0 Launch" at (400, 560) scale:1.4 color:#3B5BDB in 1.3s
  +0.3s #id:bars chart bar [Jul:20, Aug:45, Sep:82] at (1240, 560) size:(780, 480) color:#3B5BDB in 1.4s
  callout "4.1x Jump!" to bars.item[2] color:#E03131 in 0.6s
  connect hero to bars color:#64748B in 0.5s
  camera zoom:1.25 to bars.item[2] in 0.8s ease:cubic_out
  wait 0.6s
  transition wipe_left in 0.5s

@scene summary | bg:#FAFAFA | voice:"Every stage of the pipeline scaled cleanly."
  text "Core Architecture" at (960, 140) size:64 color:#141820 in 0.7s
  row gap:60 margin:180
    #id:edge draw icon:smartphone "Mobile App" color:#3B5BDB in 0.9s
    #id:api draw icon:server "Edge API" color:#0284C7 in 0.9s
    #id:db draw icon:database "Sync Engine" color:#15803D in 0.9s
  connect edge to api color:#475569 in 0.5s
  +0.1s connect api to db color:#475569 in 0.5s
  wait 0.7s
""".trimIndent()
        ),
        StarterTemplate(
            id = "tpl_funnel_reels",
            title = "Product Funnel (9:16)",
            subtitle = "Vertical Shorts/Reels layout with counters & donut",
            aspectLabel = "9:16",
            aspectRatio = "9:16",
            script = """
@canvas 1080x1920
@fps 30
@theme warm_paper
@hand stylus

@scene funnel | bg:#FBF7EE | voice:"How three thousand signups convert into active creators."
  text "Creator Funnel" at (540, 180) size:72 color:#1F2421 style:pop in 0.7s
  #id:ring chart donut [Free:55, Pro:30, Team:15] at (540, 650) size:(640, 520) color:#2B6CB0 accent:#D97706 in 1.5s
  #id:users counter 0 to 3420 "Monthly Active" at (540, 1180) suffix:"+" color:#2B6CB0 in 1.2s
  callout "45% Paid Mix" to ring.item[1] color:#D97706 in 0.6s
  wait 0.8s
""".trimIndent()
        ),
        StarterTemplate(
            id = "tpl_system_arch",
            title = "System Blueprint",
            subtitle = "Dark slate grid diagram with line trend chart",
            aspectLabel = "16:9",
            aspectRatio = "16:9",
            script = """
@canvas 1920x1080
@fps 30
@theme dark_slate
@hand stylus

@scene infra | bg:#0F172A | voice:"Distributed caching cut P99 latency below twelve milliseconds."
  text "Latency Reduction" at (960, 120) size:64 color:#F8FAFC in 0.7s
  #id:trend chart area [W1:68, W2:42, W3:21, W4:11] at (600, 560) size:(780, 480) color:#38BDF8 in 1.5s
  +0.2s #id:shield draw icon:shield "Zero Trust" at (1420, 420) scale:1.2 color:#4ADE80 in 1.1s
  #id:fast counter 68 to 11 "P99 Latency" at (1420, 760) suffix:"ms" color:#FB7185 in 1.1s
  callout "84% Faster" to trend.item[3] color:#FB7185 in 0.6s
  wait 0.7s
""".trimIndent()
        ),
        StarterTemplate(
            id = "tpl_blank",
            title = "Blank Whiteboard",
            subtitle = "Clean 16:9 canvas ready for your custom script",
            aspectLabel = "16:9",
            aspectRatio = "16:9",
            script = """
@canvas 1920x1080
@fps 30
@theme whiteboard_modern
@hand marker

@scene scene_1 | bg:#FAFAFA
  text "Your Title Here" at (960, 220) size:68 color:#141820 in 0.8s
  draw icon:sparkles "Idea" at (960, 580) scale:1.5 color:#3B5BDB in 1.2s
  wait 0.6s
""".trimIndent()
        )
    )
}
