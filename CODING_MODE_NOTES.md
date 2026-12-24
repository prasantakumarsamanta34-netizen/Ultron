# Coding mode update

Changed files
- app/.../ApiConfig.kt: added CODING_MODEL = "gemini-3.8-flash" (text model; Live model untouched).
- app/.../MainActivity.kt: Coding panel, editor tabs, preview, copy, ZIP save, home progress card, lifecycle hooks. Voice/Chat/Tools code untouched, except the old coding branch in onUltronTranscript was removed.
- app/.../CodingEngine.kt (new): Gemini REST generateContent flow, parsing, completeness checks, project persistence.
- app/.../CodingKit.kt (new): palette, ZIP writer, preview file server, syntax highlighter, jellyfish and shimmer views.

If you get HTTP 404 for the coding model, change ApiConfig.CODING_MODEL to a text model your key can use.
