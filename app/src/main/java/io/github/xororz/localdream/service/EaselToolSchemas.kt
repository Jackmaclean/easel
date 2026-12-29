package io.github.xororz.localdream.service

/**
 * Tool descriptions the phone sends to the relay in its hello. The relay
 * merges them into what Claude sees, so new app features need no relay update.
 */
object EaselToolSchemas {
    val JSON = """
[
 {
  "name": "generate_image",
  "description": "Generate images on Geoffrey's phone (Easel, local SDXL models + SDXL LoRAs, CPU, use_gpu=false). About 4-7 min per 1024 image; use each model's card settings (get_cards). Waits up to wait_seconds, else returns job_id for get_image. Prompts: SD 1.5 keyword style, most important first, max ~75 tokens; nothing is added to the prompt. SD 1.5 cannot draw readable text: make text-free art. Inputs for img2img/inpaint: init_job_id (earlier result, relay side), source_job_id (phone cache, also batch items 'JOBID_N'), init_svg (SVG markup you write: a sketch/layout the model paints over), init_url, or init_image_b64. Masks (white = repaint): mask_rects/mask_ellipses/mask_polygons (pixels) or mask_svg. Post steps run in this order: seamless, face_fix, upscale, transparent, trim, out_width/out_height (+pad, pixel), palette. batch_count>1 returns one contact sheet labelled by seed (cheap scouting; use scheduler lcm only with an LCM LoRA). Every result is saved on the phone in Pictures/Easel/Claude.",
  "inputSchema": {
   "type": "object",
   "properties": {
    "prompt": {"type": "string"},
    "negative_prompt": {"type": "string", "default": ""},
    "model": {"type": "string", "description": "Model id from phone_status. Omit to use the loaded model."},
    "style": {"type": "string", "description": "Saved style name (phone_status catalog.styles): adds its prefix/suffix/negative/LoRAs/settings; explicit params win."},
    "loras": {"type": "array", "items": {"type": "object", "properties": {"name": {"type": "string"}, "weight": {"type": "number", "default": 0.8}}, "required": ["name"]}, "description": "LoRAs from phone_status catalog.loras with strength (0.4-1.0 typical, negative allowed)."},
    "steps": {"type": "integer", "default": 25},
    "cfg": {"type": "number", "default": 7.0, "description": "On SDXL fast models (DMD2, Lightning, Turbo, Hyper) use the model card value, usually 1. Any CFG above 1 runs every step twice (about 2x the time: about 28 s per step becomes about 56 s on this phone)."},
    "width": {"type": "integer", "default": 512},
    "height": {"type": "integer", "default": 512},
    "seed": {"type": "integer", "description": "Omit for random. Batch uses seed, seed+1, ..."},
    "scheduler": {"type": "string", "description": "dpm, dpm_karras, dpm_sde, dpm_sde_karras, euler, euler_karras, euler_a, euler_a_karras, lcm"},
    "batch_count": {"type": "integer", "default": 1, "description": "1-9. >1 returns a contact sheet."},
    "init_job_id": {"type": "string"},
    "source_job_id": {"type": "string"},
    "init_svg": {"type": "string", "description": "SVG markup rendered at width x height as the img2img source."},
    "init_url": {"type": "string"},
    "init_image_b64": {"type": "string"},
    "denoise_strength": {"type": "number", "default": 0.6, "description": "img2img strength: 0.3 keeps the source, 0.8 mostly repaints."},
    "mask_rects": {"type": "array", "items": {"type": "array", "items": {"type": "number"}}, "description": "[x, y, w, h] boxes"},
    "mask_ellipses": {"type": "array", "items": {"type": "array", "items": {"type": "number"}}, "description": "[cx, cy, rx, ry]"},
    "mask_polygons": {"type": "array", "items": {"type": "array", "items": {"type": "array", "items": {"type": "number"}}}},
    "mask_feather": {"type": "integer", "default": 6},
    "mask_svg": {"type": "string", "description": "SVG mask, white shapes = repaint, rendered on black."},
    "seamless": {"type": "boolean", "description": "Second pass that repaints the wrap seams so the image tiles."},
    "seamless_denoise": {"type": "number", "default": 0.8},
    "face_fix": {"type": "boolean", "description": "Find small faces and repaint them at full resolution (square images)."},
    "face_prompt": {"type": "string"},
    "face_denoise": {"type": "number", "default": 0.4},
    "people": {"type": "integer", "description": "How many people to paint (2-4). Read from the prompt when left out. SDXL: each person gets a skeleton before painting, so bodies do not merge (needs pose control installed)."},
    "people_check": {"type": "boolean", "description": "Paint once more when a person is missing (adds a full paint)."},
    "tune": {"type": "boolean", "default": true, "description": "Speed LoRA for normal SDXL models at few steps, and the photo or drawn look held in the first steps."},
    "control_type": {"type": "string", "description": "SDXL models: sketch_xl, lineart_xl, canny_xl or depth_xl (T2I-Adapter; needs width=height=1024; optional control_scale 0.1-1.5 and control_end 0-1). SD 1.5 models: canny, lineart, scribble, softedge or tile. Keeps the layout of the source picture (init_*/source_job_id), which is then used only as the control picture (txt2img; denoise_strength is ignored unless control_also_img2img). Must be installed (install_controlnet; phone_status lists controlnets)."},
    "control_mode": {"type": "string", "description": "How the control picture is made: auto (default), lines or edges. lines = the source is a line drawing (dark strokes on a light page) used as-is; edges = edge-finding (photos, painted pictures). auto picks lines for an init_svg with little dark ink. For SVG guides: draw outlines only (stroke 2-4 px, no dark fills), white page."},
    "control_scale": {"type": "number", "default": 1.0},
    "control_also_img2img": {"type": "boolean", "description": "Also use the source picture as the img2img start."},
    "upscale": {"type": "string", "description": "true = 4x with the built-in upscaler (runs on GPU/CPU)"},
    "transparent": {"type": "boolean", "description": "Remove the background (alpha PNG). Best with a plain background in the prompt. Halo clean-up (defringe) is on by default."},
    "defringe": {"type": "boolean", "default": true, "description": "With transparent: remove the light halo left from the old background."},
    "cutout": {"type": "string", "description": "Background removal: ai (cut-out model, default with transparent), guide (inside the outer outline of the init_svg guide; exact shape, ignores anything painted outside it) or both (keep only what both agree on). Implies transparent."}, "cutout_grow": {"type": "integer", "default": 0, "description": "guide/both: extra px the guide outline is widened (512 px scale). The outline line itself is always kept."},
    "clean_corners": {"type": "boolean", "description": "Remove small marks in the corners that are not joined to the subject (fake signatures). Works on cut-outs and on plain backgrounds; busy backgrounds are left alone."},
    "trim": {"type": "boolean", "description": "Crop to the visible content (after transparent)."},
    "out_width": {"type": "integer", "description": "Exact output size; content is fitted and centred."},
    "out_height": {"type": "integer"},
    "pad": {"type": "number", "description": "Padding fraction for out_width/out_height, e.g. 0.08"},
    "pixel": {"type": "boolean", "description": "Box-average downscale for crisp small icons / pixel art."},
    "palette": {"type": "array", "items": {"type": "string"}, "description": "Hex colours; every pixel snaps to the nearest."},
    "nine_patch": {"type": "array", "items": {"type": "integer"}, "description": "[left, top, right, bottom] stretch insets in px: output becomes an Android .9.png (1 px marker border)."},
    "use_gpu": {"type": "boolean", "default": true},
    "wait_seconds": {"type": "integer", "default": 100}
   },
   "required": ["prompt"]
  }
 },
 {
  "name": "postprocess",
  "description": "Post-process an existing image on the phone without generating: corner clean-up, background removal (with halo clean-up), trim, exact size, padding, pixel downscale, palette, upscale. Source: source_job_id (any earlier job id, or 'JOBID_N' for a batch item), image_url or image_b64. Returns the new image and caches it under this job's id.",
  "inputSchema": {
   "type": "object",
   "properties": {
    "source_job_id": {"type": "string"},
    "image_url": {"type": "string"},
    "image_b64": {"type": "string"},
    "transparent": {"type": "boolean"},
    "defringe": {"type": "boolean", "default": true},
    "clean_corners": {"type": "boolean", "description": "Remove fake signatures / stray marks in the corners."},
    "cutout": {"type": "string", "description": "Background removal: ai (cut-out model, default with transparent), guide (inside the outer outline of the init_svg guide; exact shape, ignores anything painted outside it) or both (keep only what both agree on). Implies transparent."}, "cutout_grow": {"type": "integer", "default": 0, "description": "guide/both: extra px the guide outline is widened (512 px scale). The outline line itself is always kept."},
    "guide_svg": {"type": "string", "description": "Guide for cutout guide/both. Not needed when source_job_id was made from an init_svg (Easel remembers it)."},
    "trim": {"type": "boolean"},
    "out_width": {"type": "integer"},
    "out_height": {"type": "integer"},
    "pad": {"type": "number"},
    "pixel": {"type": "boolean"},
    "palette": {"type": "array", "items": {"type": "string"}},
    "nine_patch": {"type": "array", "items": {"type": "integer"}},
    "upscale": {"type": "string"},
    "wait_seconds": {"type": "integer", "default": 100}
   }
  }
 },
 {
  "name": "make_sheet",
  "description": "Pack earlier results (job ids cached on the phone, incl. 'JOBID_N' batch items and postprocess results) into one sprite sheet / atlas PNG. Returns the sheet plus a JSON frame map (x, y, w, h per name). With transparent/trim each cell is cut out (halo removed) and cropped before packing; cells that are already cut-outs are not cut again. Allow ~10 s per cell for transparent.",
  "inputSchema": {"type": "object", "properties": {"job_ids": {"type": "array", "items": {"type": "string"}}, "names": {"type": "array", "items": {"type": "string"}}, "cell": {"type": "integer", "default": 128}, "columns": {"type": "integer"}, "padding": {"type": "integer", "default": 0}, "transparent": {"type": "boolean"}, "trim": {"type": "boolean"}, "defringe": {"type": "boolean", "default": true}, "clean_corners": {"type": "boolean"}, "cutout": {"type": "string", "description": "Background removal: ai (cut-out model, default with transparent), guide (inside the outer outline of the init_svg guide; exact shape, ignores anything painted outside it) or both (keep only what both agree on). Implies transparent."}, "cutout_grow": {"type": "integer", "default": 0, "description": "guide/both: extra px the guide outline is widened (512 px scale). The outline line itself is always kept."}, "wait_seconds": {"type": "integer", "default": 60}}, "required": ["job_ids"]}
 },
 {
  "name": "save_style",
  "description": "Save (or delete) a named style on the phone for consistent asset sets: prompt prefix/suffix, negative, LoRAs, model and settings (and optionally a fixed seed). Use style=name in generate_image. Geoffrey can also pick styles in the app.",
  "inputSchema": {"type": "object", "properties": {"name": {"type": "string"}, "prefix": {"type": "string"}, "suffix": {"type": "string"}, "negative": {"type": "string"}, "model": {"type": "string"}, "loras": {"type": "array", "items": {"type": "object", "properties": {"name": {"type": "string"}, "weight": {"type": "number"}}}}, "steps": {"type": "integer"}, "cfg": {"type": "number"}, "scheduler": {"type": "string"}, "width": {"type": "integer"}, "height": {"type": "integer"}, "seed": {"type": "integer"}, "notes": {"type": "string"}, "delete": {"type": "boolean"}}, "required": ["name"]}
 },
 {
  "name": "install_controlnet",
  "description": "Install control types on the phone. SDXL (T2I-Adapter, 316 MB each, about 2 min): sketch_xl, lineart_xl, canny_xl, depth_xl, pose_xl. SD 1.5 ControlNet: lineart, scribble, softedge, tile, canny. Each SD 1.5 type downloads ~720 MB and converts on the phone to ~400 MB (several minutes each). Returns a job_id if not done within wait_seconds; check with get_image. Installs without asking (Geoffrey's auto-install setting).",
  "inputSchema": {"type": "object", "properties": {"types": {"type": "array", "items": {"type": "string"}}, "wait_seconds": {"type": "integer", "default": 120}}, "required": ["types"]}
 },
 {
  "name": "install_lora",
  "description": "Install an SDXL (or Pony / Illustrious) LoRA from a direct download URL (e.g. a Hugging Face resolve link) into Easel's LoRA library. Installs without asking when Geoffrey's auto-install setting is on (default), otherwise he is asked on the phone. Returns its card (trained tags) when done. Then set its Auto card with set_card.",
  "inputSchema": {"type": "object", "properties": {"url": {"type": "string"}, "name": {"type": "string"}, "wait_seconds": {"type": "integer", "default": 240}}, "required": ["url"]}
 },
 {
  "name": "install_model",
  "description": "Download and import an SDXL checkpoint (.safetensors, ~7 GB) or a ready-made SDXL package (.zip) from a direct URL. Installs without asking when Geoffrey's auto-install setting is on (default). Import takes several minutes; poll with get_image. Then set its Auto card with set_card.",
  "inputSchema": {"type": "object", "properties": {"url": {"type": "string"}, "name": {"type": "string"}, "clip_skip": {"type": "integer", "default": 1}, "wait_seconds": {"type": "integer", "default": 60}}, "required": ["url"]}
 },
 {
  "name": "install_embedding",
  "description": "Install a textual-inversion embedding (.safetensors, SD 1.5) into Easel, e.g. a negative embedding like EasyNegative. Use it by writing its name in the negative prompt. Installs without asking when Geoffrey's auto-install setting is on.",
  "inputSchema": {"type": "object", "properties": {"url": {"type": "string"}, "name": {"type": "string"}, "wait_seconds": {"type": "integer", "default": 60}}, "required": ["url"]}
 },
 {
  "name": "get_cards",
  "description": "Read Easel's Auto cards: for every model and LoRA, what it is good at (subjects), trigger words, weight and best settings, plus the list of subjects and Geoffrey's own subjects with their prompt words. Auto mode and Ask Easel use these cards to pick models and LoRAs.",
  "inputSchema": {"type": "object", "properties": {}}
 },
 {
  "name": "set_card",
  "description": "Write the Auto card of one model or LoRA on the phone (after installing it, look it up and set this). kind: model or lora. id: model id or LoRA name as phone_status shows. cats: subjects it is good at (existing subjects, or new ones defined in new_subjects). LoRA: weight and triggers (comma separated trigger words; Auto only suggests them). Model: steps, cfg, scheduler (0 / empty = keep the user's). new_subjects: {subject: [prompt words that mean it]} to add subjects Auto can recognise. Set cats to [] to keep Auto from ever picking it.",
  "inputSchema": {"type": "object", "properties": {"kind": {"type": "string", "enum": ["model", "lora"]}, "id": {"type": "string"}, "cats": {"type": "array", "items": {"type": "string"}}, "weight": {"type": "number"}, "triggers": {"type": "string"}, "steps": {"type": "integer"}, "cfg": {"type": "number"}, "scheduler": {"type": "string"}, "notes": {"type": "string"}, "title": {"type": "string", "description": "Display name shown on the phone (the file name stays the id)"}, "new_subjects": {"type": "object", "additionalProperties": {"type": "array", "items": {"type": "string"}}}}, "required": ["kind", "id"]}
 },
 {
  "name": "edit_with_words",
  "description": "Run Easel's own edit pipeline on a picture, exactly as the app does: the language model (home server first) reads the instruction, the vision model on the home server finds the thing, the phone erases or repaints only that area (small things close up). One change per call. Source: source_job_id (an earlier result on the phone) or image_url. Takes 5-8 min. The result's meta.note says what was planned, who planned it, who found the thing and where (box in pixels), so a wrong edit can be traced to the step that failed.",
  "inputSchema": {"type": "object", "properties": {"instruction": {"type": "string", "description": "Plain words: make her coat red / remove the lamp / add a lantern on the table / make it night"}, "source_job_id": {"type": "string"}, "image_url": {"type": "string"}, "model": {"type": "string", "description": "SDXL model id; omit for Auto"}, "description": {"type": "string", "description": "Short description of the picture (style and subject); used as prompt context"}, "strength": {"type": "number", "description": "Repaint strength 0.3-1.0; omit for the app default"}, "wait_seconds": {"type": "integer", "default": 100}}, "required": ["instruction"]}
 }
]
""".trimIndent()
}
