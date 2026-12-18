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
@theme notebook_paper      # whiteboard_modern | warm_paper | dark_slate | notebook_paper | notebook_dark | chalkboard | blueprint | kraft_paper | midnight_oled | pastel_kids | bold_comic | minimal_corporate | cyber_neon | sepia_vintage | mint_studio | clinical_lab | nature_doc
@hand marker               # marker | stylus | pencil | pen | chalk | brush | finger | none
@font sans                 # sans | serif | mono | hand | condensed
@sfx auto                  # auto | none | whoosh | pop | chime | tick | scribble | swipe | erase | ... | "<file.mp3>" (from Library/SFX/ or Downloads)

Scene & Commands:
@scene intro | pattern:dots_dense | grain:0.4 | vignette:0.15 | voice:"..." | voice_file:"narration.mp3" | voice_volume:1.0 | music:"downloads/track.mp3" | music_volume:0.45
  #id:hero draw icon:rocket "Launch" at (380, 540) scale:1.3 in 1.2s color:#3B5BDB shadow:card material:paper
  #id:orb shape orbital at (640, 540) size:(240, 240) fill:#60A5FA color:#2C5282 rings:3 in 0.8s
  #id:wave1 shape wave at (640, 540) size:(420, 100) cycles:3 color:#3B5BDB in 0.8s
  #id:card1 card at (1360, 520) size:(540, 320) fill:#FBF8F1 border:#2C5282 radius:20 shadow:card material:paper title:"Key Principle" divider:true
    text "**Hund's Rule**: fill orbitals _{singly} first [bg:#FEF08A|important]." size:30 color:#1E242B
    formula "\\sum_{i=1}^{n} \\sqrt{x_i} + \\text{ const} = \\boxed{E}" size:46 sticker:true sticker_color:#FFFFFF
  +0.3s #id:bars chart bar [Q1:20, Q2:48, Q3:85] title:"Growth" at (1220, 540) size:(760, 460) in 1.4s
  callout "4.2x!" to bars.item[2] color:#E03131 in 0.6s
  connect hero to bars label:"HTTP/2" color:#475569 route:elbow arrows:both head:diamond dashed:true flow:true in 0.6s
  animate #orb move:(120, -20) scale:1.15 rotate:15 bob:false spin:false shake:false in 0.8s ease:cubic_in_out
  counter 0 to 85 "Growth" at (420, 820) suffix:"%" in 1.1s
  text "Headline **Bold** \\sigma_{1s}" at (960, 140) size:64 style:highlight material:watercolor in 0.8s
  row gap:40 margin:140
    draw icon:server "API"
    draw icon:database "Data"
  camera zoom:1.25 tilt_x:12 tilt_y:-6 roll:2 to bars.item[2] in 0.8s ease:expo_out
  sfx paper_slide   # whoosh | pop | soft_pop | chime | tick | scribble | swipe | ink_swipe | paper_slide | erase | success | alert | flip | thud | sparkle | none
  wait 0.5s
  transition push_left in 0.5s   # wipe_left/right/up/down | push_left/right/up/down | fade | zoom_out | zoom_in | iris

# Universal Overrides (can be placed at bottom of script to set fixed values or min..max bounds):
override icon_scale:0.5..2.0 font_size:24..96 speed:0.4..2.5 move:0.5..1.5 zoom:0.7..2.2 write_volume:0.4

Charts: bar, hbar, donut, pie, line, area, table, gauge, funnel, timeline, kpi, scatter, histogram, box_plot
Shapes: rect, circle, ellipse, pill, divider, orbital, brace, dot, triangle, diamond, hexagon, star, arrow_block, chevron, speech_bubble, thought_bubble, cloud, banner, cylinder, blob, number_line, wave, axis, arc, highlight_band, coordinate_plane, magnifier, resistor, capacitor, spring_coil, lens_convex, prism
Materials: flat, paper, watercolor, glass, chalk, torn_paper | Shadows: none, soft, card, stacked, hard, float, glow | Patterns: dots_subtle, dots_dense, grid, ruled, isometric, crosshair, none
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
        ),
        StarterTemplate(
            id = "tpl_notebook_explainer",
            title = "Notebook Science Explainer",
            subtitle = "Dot-grid notebook, tactile cards, orbitals, formulas & 2.5D tilt",
            aspectLabel = "16:9",
            aspectRatio = "16:9",
            script = """
@canvas 1920x1080
@fps 30
@theme notebook_paper
@hand none

@scene orbitals | pattern:dots_dense | grain:0.4 | vignette:0.15 | voice:"Molecular Orbital Theory combines atomic orbitals into bonding states."
  text "**Molecular Orbital Theory**: *From Particles to Waves*" at (960, 110) size:56 color:#2C5282 in 0.7s
  #id:ha shape orbital at (480, 540) size:(260, 260) fill:#60A5FA color:#2C5282 rings:3 in 0.8s
  +0.2s #id:hb shape orbital at (1040, 540) size:(260, 260) fill:#60A5FA color:#2C5282 rings:3 in 0.8s
  +0.2s connect ha to hb color:#2C5282 arrows:both dashed:true in 0.6s
  +0.2s #id:rule card at (1520, 520) size:(560, 380) fill:#FBF8F1 border:#2C5282 radius:22 shadow:card title:"Bond Order" divider:true
    text "Stable bond when **bonding** > antibonding." size:28 color:#1E242B
    formula "\\frac{1}{2}(10 - 6) = 2" size:54 sticker:true sticker_color:#FFFFFF sticker_outer:#2C5282 shadow:soft
  animate #ha move:(60, 0) scale:1.08 in 0.9s ease:cubic_in_out
  +0.1s camera tilt_x:8 tilt_y:-4 zoom:1.06 in 1.0s ease:cubic_out
  sfx paper_slide
  wait 0.8s
""".trimIndent()
        ),
        StarterTemplate(
            id = "tpl_square_checklist",
            title = "Square Social Checklist (1:1)",
            subtitle = "1080x1080 minimal corporate checklist & key takeaway",
            aspectLabel = "1:1",
            aspectRatio = "1:1",
            script = """
@canvas 1080x1080
@fps 30
@theme minimal_corporate
@hand pen

@scene checklist_scene | pattern:dots_subtle
  text "**3 Habits for Deep Focus**" at (540, 120) size:50 color:#0F172A in 0.7s
  #id:list card at (540, 560) size:(840, 620) fill:#FFFFFF border:#1D4ED8 radius:24 shadow:card title:"Daily Routine" divider:true padding:36 gap:20 in 0.5s
    text "☑ Block 90-minute morning sprint" align:left size:32 in 0.4s
    text "☑ Silence notifications & batch email" align:left size:32 in 0.4s
    text "☐ Review 3 wins before closing laptop" align:left size:32 in 0.4s
  wait 0.8s
""".trimIndent()
        ),
        StarterTemplate(
            id = "tpl_portrait_story",
            title = "Kids & Storytelling (4:5)",
            subtitle = "1080x1350 pastel canvas with nature icons & thought bubble",
            aspectLabel = "4:5",
            aspectRatio = "4:5",
            script = """
@canvas 1080x1350
@fps 30
@theme pastel_kids
@hand brush

@scene story_1
  text "**Why Do Leaves Change Color?**" at (540, 130) size:48 color:#2D3142 in 0.7s
  #id:sun draw icon:sun at (840, 320) scale:1.4 color:#F59E0B in 0.7s
  #id:tree draw icon:tree "Green Chlorophyll" at (340, 640) scale:2.1 color:#059669 in 1.0s
  +0.2s #id:leaf draw icon:leaf "Autumn Pigments" at (740, 640) scale:2.0 color:#FF6B6B in 1.0s
  #id:bubble shape thought_bubble at (540, 1020) size:(780, 220) fill:#FFFFFF border:#4ECDC4 in 0.6s
  text "Shorter days reveal hidden **gold & red**!" at (540, 990) size:30 color:#2D3142 in 0.5s
  wait 0.8s
""".trimIndent()
        ),
        StarterTemplate(
            id = "tpl_biology_chalkboard",
            title = "Biology Chalkboard Lesson",
            subtitle = "16:9 chalkboard with chalk hand, DNA, cell & enzyme scissors",
            aspectLabel = "16:9",
            aspectRatio = "16:9",
            script = """
@canvas 1920x1080
@fps 30
@theme chalkboard
@hand chalk

@scene bio_1
  text "**CRISPR Gene Editing**" at (960, 110) size:60 color:#F8FAFC in 0.7s
  #id:dna draw icon:dna "Target DNA" at (440, 520) scale:2.0 color:#34D399 in 1.0s
  +0.2s #id:cas9 draw icon:scissors "Cas9 Enzyme" at (960, 520) scale:1.9 color:#FBBF24 in 0.9s
  +0.2s #id:cell draw icon:cell "Edited Cell" at (1480, 520) scale:2.0 color:#60A5FA in 1.0s
  connect dna to cas9 label:"Guide RNA" color:#F8FAFC in 0.5s
  connect cas9 to cell label:"Repair" color:#34D399 in 0.5s
  wait 0.8s
""".trimIndent()
        ),
        StarterTemplate(
            id = "tpl_math_numberline",
            title = "Math & Number Line",
            subtitle = "16:9 warm paper with pencil hand, formula & number line",
            aspectLabel = "16:9",
            aspectRatio = "16:9",
            script = """
@canvas 1920x1080
@fps 30
@theme warm_paper
@hand pencil

@scene math_1 | pattern:grid
  text "**Visualizing Integers & Sums**" at (960, 120) size:56 color:#1F2421 in 0.7s
  #id:nl shape number_line at (960, 460) size:(1200, 100) points:11 color:#2B6CB0 stroke:4 in 1.0s
  #id:eq formula "\\sum_{k=1}^{5} k = \\frac{5 \\cdot 6}{2} = \\boxed{15}" at (960, 760) size:58 sticker:true sticker_color:#FFFFFF in 0.9s
  wait 0.8s
""".trimIndent()
        ),
        StarterTemplate(
            id = "tpl_chemistry_reaction",
            title = "Chemistry Reaction Walkthrough",
            subtitle = "Clinical lab theme, apparatus, reaction equation & pH scale",
            aspectLabel = "16:9",
            aspectRatio = "16:9",
            script = """
@canvas 1920x1080
@fps 30
@theme clinical_lab
@hand pen

@scene reaction | pattern:grid
  text "**Neutralization Reaction**" at (960, 110) size:58 color:#0F172A in 0.7s
  #id:acid card at (420, 440) size:(420, 180) fill:#FEE2E2 border:#DC2626 radius:18 shadow:card
    text "HCl _{(aq)} + NaOH _{(aq)}" size:34 color:#991B1B
  #id:salt card at (1500, 440) size:(420, 180) fill:#DCFCE7 border:#16A34A radius:18 shadow:card
    text "NaCl _{(aq)} + H_{2}O _{(l)}" size:34 color:#166534
  connect acid to salt label:"Exothermic ΔH < 0" arrows:end color:#0284C7 in 0.7s
  draw icon:beaker "Titration" at (960, 780) scale:1.3 color:#0284C7 in 0.9s
  wait 0.8s
""".trimIndent()
        ),
        StarterTemplate(
            id = "tpl_physics_optics",
            title = "Physics Optics & Waves",
            subtitle = "Blueprint theme with convex lens, prism, and wave propagation",
            aspectLabel = "16:9",
            aspectRatio = "16:9",
            script = """
@canvas 1920x1080
@fps 30
@theme blueprint
@hand stylus

@scene optics | pattern:crosshair
  text "**Refraction & Wave Optics**" at (960, 110) size:56 color:#F8FAFC in 0.7s
  #id:lens shape lens_convex at (760, 460) size:(140, 320) fill:#38BDF8 opacity:0.35 color:#E0F2FE stroke:4 in 0.8s
  #id:prism shape prism at (1320, 460) size:(240, 240) fill:#A78BFA opacity:0.3 color:#DDD6FE stroke:4 in 0.8s
  connect lens to prism label:"Focal Ray" arrows:end color:#FACC15 in 0.7s
  #id:wave shape wave at (960, 820) size:(920, 120) cycles:4 color:#38BDF8 stroke:4 in 0.9s
  wait 0.8s
""".trimIndent()
        )
    )
}
