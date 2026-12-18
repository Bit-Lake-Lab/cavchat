"""Write models/catalog.json (docs/API.md section 3 of cavs-kmp, plus "status") from the
entries below and the sizes the repository reports.

    python3 -I catalog.py STATS.json OUT.json

STATS.json is what import.sh collects: {"<model>": <`cavsdb model stats --json`>, ...}.
Every entry follows Google AI Edge Gallery 1.0.25's allowlist (model_allowlists/1_0_25.json):
its tasks, default configuration and minimum memory, and the capabilities it lists, named as
the app's catalog names them (text, image, audio, tools, thinking, embed, embed_image, segment,
speak, transcribe). "bytes" is what the
repository holds for the model the entry names (its stored objects: what a device that has
none of it pulls, before the transport's compression).

"status":
  ready            runs on the CAVS Mesh native engine from this repository (checked)
  runtime-pending  stored, signed and served; the runtime does not run it yet
  system           the platform's own service (Gallery's ML Kit entries); nothing to download

A "model" of the form "files:<key>" would name a file stored as an object (namespace "files")
rather than a model; no entry needs one now (Magic touch's .task is converted, and kept as the
file files/magic-touch/interactive_segmentation.task besides).
"""

import json
import sys

SOURCE = "http://127.0.0.1:8787"

GEMMA4_LICENSE = {"id": "apache-2.0", "url": "https://ai.google.dev/gemma/docs/gemma_4_license", "mustAccept": False}
GEMMA_LICENSE = {"id": "gemma", "url": "https://ai.google.dev/gemma/terms", "mustAccept": True}
APACHE = {"id": "apache-2.0", "url": "https://www.apache.org/licenses/LICENSE-2.0", "mustAccept": False}
CC_BY = {"id": "cc-by-4.0", "url": "https://creativecommons.org/licenses/by/4.0/", "mustAccept": False}

LLM_TASKS4 = ["llm_chat", "llm_prompt_lab", "llm_agent_chat", "llm_ask_image", "llm_ask_audio"]


# Kyutai's Pocket TTS: Gallery has one entry for its seven languages; the runtime runs a model
# for each (languages/<language>). The English one keeps Gallery's id.
POCKET_LANGUAGES = [
    ("en", "English", "alba, azelma, cosette, eponine, fantine, javert, jean and marius"),
    ("fr", "French", "alba and estelle"),
    ("de", "German", "alba and juergen"),
    ("es", "Spanish", "alba and lola"),
    ("it", "Italian", "alba and giovanni"),
    ("pt", "Portuguese", "alba and rafael"),
    ("nl", "Dutch", "alba and daan"),
]
POCKET_TTS = [
    dict(id="pocket-tts-100m" if code == "en" else f"pocket-tts-100m-{code}",
         displayName=f"PocketTTS 100M ({language})",
         description=f"Kyutai PocketTTS 100M, {language} text to speech; voices {voices}. Speaks "
                     "at its own pace (speed 1 only).",
         model=f"pocket-tts-{code}", minRamGb=4, tasks=["tts"], capabilities=["speak"],
         defaults={"devices": ["cpu"]},
         license=CC_BY, origin=("kyutai/pocket-tts-without-voice-cloning", "0fc18535ef60b43603130f82832a2b6dbbe6b04b"),
         status="ready")
    for code, language, voices in POCKET_LANGUAGES
]


def llm_defaults(top_k, top_p, temperature, max_tokens, devices, max_context=None):
    d = {"topK": top_k, "topP": top_p, "temperature": temperature, "maxTokens": max_tokens}
    if max_context:
        d["maxContext"] = max_context
    d["devices"] = devices
    return d


ENTRIES = [
    dict(id="gemma-4-e2b-it", displayName="Gemma 4 E2B",
         description="Gemma 4 E2B, instruction-tuned: text, image and audio input, thinking, "
                     "tool calls, up to 32K context.",
         model="gemma-4-e2b-it", minRamGb=8, tasks=LLM_TASKS4,
         capabilities=["text", "image", "audio", "tools", "thinking"],
         defaults=llm_defaults(64, 0.95, 1.0, 4000, ["gpu", "cpu"], 32000),
         license=GEMMA4_LICENSE, origin=("google/gemma-4-E2B-it", "4adf15748de9e1a0097b6274cee9c15836c41c37"),
         status="ready"),
    dict(id="gemma-4-e4b-it", displayName="Gemma 4 E4B",
         description="Gemma 4 E4B, instruction-tuned: text, image and audio input, thinking, "
                     "tool calls, up to 32K context.",
         model="gemma-4-e4b-it", minRamGb=12, tasks=LLM_TASKS4,
         capabilities=["text", "image", "audio", "tools", "thinking"],
         defaults=llm_defaults(64, 0.95, 1.0, 4000, ["gpu", "cpu"], 32000),
         license=GEMMA4_LICENSE, origin=("google/gemma-4-E4B-it", "4ecc2ba63bcac23ba4a767fc87025b1450f84c9c"),
         status="ready"),
    dict(id="embeddinggemma-2-740m", displayName="EmbeddingGemma 2",
         description="EmbeddingGemma 2 (740M): multimodal embeddings of text, images, audio and "
                     "video, for search, retrieval and decisions.",
         model="embeddinggemma-2", minRamGb=4,
         tasks=["smart_album", "video_moment_finder", "decision_lab"],
         capabilities=["embed", "embed_image"],
         defaults={"devices": ["gpu", "cpu"]},
         license=APACHE, origin=("google/embeddinggemma-2", "f9972ac22e696a105c482202646979e33e4b5a1e"),
         status="ready"),  # its images and sounds since cavs-mesh #211
    # Not in Gallery 1.0.25: a text embedder, for the features that embed text only.
    dict(id="embeddinggemma-300m", displayName="EmbeddingGemma 300M",
         description="EmbeddingGemma 300M: text embeddings (768 dimensions, over 100 languages) "
                     "for search, retrieval and decisions over text. No images or sounds.",
         model="embeddinggemma-300m", minRamGb=2,
         tasks=["decision_lab", "biosafety_docs"],
         capabilities=["embed"],
         defaults={"devices": ["cpu"]},
         license=GEMMA_LICENSE, origin=("unsloth/embeddinggemma-300m", "bfa3c846ac738e62aa61806ef9112d34acb1dc5a"),
         status="ready"),
    # Gemma 3n: text only for now. The runtime does not read its vision and audio towers yet
    # (they are stored, in the model's `#hf`), nor run it on the GPU.
    dict(id="gemma-3n-e2b-it", displayName="Gemma 3n E2B",
         description="Gemma 3n E2B, instruction-tuned, 4096 tokens of context. Text only for "
                     "now: images and audio are not read yet.",
         model="gemma-3n-e2b-it", minRamGb=8,
         tasks=["llm_chat", "llm_prompt_lab"],
         capabilities=["text"],
         defaults=llm_defaults(64, 0.95, 1.0, 4096, ["cpu"]),
         license=GEMMA_LICENSE, origin=("unsloth/gemma-3n-E2B-it", "c4291af6285b4f90d88bdf6f9a634a8d2f262cc8"),
         status="ready"),
    dict(id="gemma-3n-e4b-it", displayName="Gemma 3n E4B",
         description="Gemma 3n E4B, instruction-tuned, 4096 tokens of context. Text only for "
                     "now: images and audio are not read yet.",
         model="gemma-3n-e4b-it", minRamGb=12,
         tasks=["llm_chat", "llm_prompt_lab"],
         capabilities=["text"],
         defaults=llm_defaults(64, 0.95, 1.0, 4096, ["cpu"]),
         license=GEMMA_LICENSE, origin=("unsloth/gemma-3n-E4B-it", "45e9fb1dd0e34db5ff9db1f43a49ac5d8e8b8778"),
         status="ready"),
    dict(id="gemma-3-1b-it", displayName="Gemma 3 1B",
         description="Gemma 3 1B, instruction-tuned, 4-bit: a small, fast text model.",
         model="gemma-3-1b-it", minRamGb=6, tasks=["llm_chat", "llm_prompt_lab"],
         capabilities=["text"],
         defaults=llm_defaults(64, 0.95, 1.0, 1024, ["gpu", "cpu"]),
         license=GEMMA_LICENSE, origin=("unsloth/gemma-3-1b-it", "5b11413a10db4e486ef16a20101fd028f8f2499c"),
         status="ready"),
    dict(id="functiongemma-270m-tiny-garden", displayName="TinyGarden 270M",
         description="FunctionGemma 270M for Tiny Garden. Google's fine-tune is published only as "
                     "a gated LiteRT file, so this is the base FunctionGemma 270M given the game's "
                     "functions.",
         model="functiongemma-270m-it", minRamGb=6, tasks=["llm_tiny_garden"],
         capabilities=["text", "tools"],
         defaults=llm_defaults(64, 0.95, 0.0, 1024, ["cpu"]),
         license=GEMMA_LICENSE, origin=("unsloth/functiongemma-270m-it", "79eaaa84125b897f5a0ad6638362b864fec813ad"),
         status="ready"),
    dict(id="functiongemma-270m-mobile-actions", displayName="MobileActions 270M",
         description="FunctionGemma 270M fine-tuned on Google's Mobile Actions dataset: phone "
                     "actions as function calls.",
         model="functiongemma-270m-mobile-actions", minRamGb=6, tasks=["llm_mobile_actions"],
         capabilities=["text", "tools"],
         defaults=llm_defaults(64, 0.95, 0.0, 1024, ["cpu"]),
         license=GEMMA_LICENSE,
         origin=("litert-community/FunctionGemma_270M_Mobile_Actions", "e2226c1def35c5443942ebdb90a1da2a9eda836a"),
         status="ready"),
    dict(id="magic-touch", displayName="Magic touch",
         description="Interactive segmentation: the object at a point of an image (a MobileNetV3-like "
                     "network with its own decoder).",
         model="magic-touch", minRamGb=2, tasks=["mp_scrapbook"],
         capabilities=["segment"], defaults={"devices": ["cpu"]},
         license=APACHE,
         origin=("litert-community/MediaPipe-InteractiveSegmenter-MagicTouch", "61de3ef0dcf18e1ad21636bb206439dff5cf516d"),
         status="ready"),
    dict(id="system-tts", displayName="System TTS",
         description="The platform's text to speech (Gallery's ML Kit TTS): Android TextToSpeech, "
                     "AVSpeechSynthesizer on iOS and macOS.",
         model="", minRamGb=0, tasks=["tts"], capabilities=["speak"], defaults={},
         license={"id": "platform", "url": "", "mustAccept": False}, origin=("", ""), status="system"),
    # Speech runs on the CPU (the runtime refuses the GPU for it).
    dict(id="kokoro-82m", displayName="Kokoro 82M",
         description="Kokoro 82M text to speech, 54 voices. It reads English text (American and "
                     "British voices); its Spanish, French, Hindi, Italian, Portuguese, Japanese "
                     "and Chinese voices take phonemes, not text.",
         model="kokoro-82m", minRamGb=4, tasks=["tts"], capabilities=["speak"],
         defaults={"devices": ["cpu"]},
         license=APACHE, origin=("hexgrad/Kokoro-82M", "f3ff3571791e39611d31c381e3a41a3af07b4987"),
         status="ready"),
    *POCKET_TTS,
    dict(id="phonon-31m-en", displayName="Phonon 31M",
         description="Gradium Phonon 31M English text to speech, one voice. Speaks at its own "
                     "pace (speed 1 only).",
         model="phonon-31m-en", minRamGb=4, tasks=["tts"], capabilities=["speak"],
         defaults={"devices": ["cpu"]},
         license=APACHE, origin=("gradium/phonon-31m-en", "0a1604157a6c659480e779361a61f809451d0d49"),
         status="ready"),
    dict(id="system-asr", displayName="System ASR",
         description="The platform's speech recognition (Gallery's ML Kit ASR): Android "
                     "SpeechRecognizer, SFSpeechRecognizer on iOS and macOS.",
         model="", minRamGb=0, tasks=["asr"], capabilities=["transcribe"], defaults={},
         license={"id": "platform", "url": "", "mustAccept": False}, origin=("", ""), status="system"),
    dict(id="parakeet-tdt-0.6b-v3", displayName="Parakeet TDT 0.6B",
         description="NVIDIA Parakeet TDT 0.6B v3 speech recognition, 25 European languages.",
         model="parakeet-tdt-0.6b-v3", minRamGb=4, tasks=["asr"], capabilities=["transcribe"],
         defaults={"devices": ["gpu", "cpu"]},
         license=CC_BY, origin=("nvidia/parakeet-tdt-0.6b-v3", "541d1f99c6b0c3cd0b11a95167540bb8edefd82b"),
         status="ready"),
]

FIELDS = ["id", "displayName", "description", "model", "bytes", "minRamGb", "tasks", "capabilities",
          "defaults", "license", "origin", "status"]


def main(stats_path, out_path):
    with open(stats_path) as f:
        stats = json.load(f)
    models = []
    for e in ENTRIES:
        e = dict(e)
        if e["status"] == "system":
            e["bytes"] = 0
        else:
            s = stats.get(e["model"])
            if s is None:
                raise SystemExit(f"{e['id']}: {e['model']} is not in the repository's stats")
            e["bytes"] = s["stored_object_bytes"]
        repo, rev = e["origin"]
        e["origin"] = {"repo": repo, "revision": rev}
        models.append({k: e[k] for k in FIELDS})
    out = {"schema": 1, "source": SOURCE, "models": models}
    with open(out_path, "w") as f:
        json.dump(out, f, indent=2, ensure_ascii=False)
        f.write("\n")
    print(f"{out_path}: {len(models)} entries")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
