# Tool-calling cases

One case per line: `{"id", "system"?, "prompt", "tools", "expect"}`. `tools` is the
OpenAI format (`[{"type": "function", "function": {"name", "description",
"parameters"}}]`), which both runtimes take as is: CAVS Mesh through the chat request's
`tools`, LiteRT-LM through `litert_lm_conversation_config_set_tools`. `system`, when
present, is the conversation's first message. `expect` is what `report.py` scores:

- `{"name", "arguments"}`: a call to `name` whose arguments include these values
  (strings compared case-insensitively, numbers as numbers; extra arguments are fine);
- `{"name": null, "content"}`: no call, and the text contains `content`.

Every case runs once, greedy, in a fresh conversation, with thinking off.

| file | model | sides |
|---|---|---|
| `gemma4.jsonl` | Gemma 4 E4B and E2B | both |
| `mobile_actions.jsonl` | FunctionGemma 270M Mobile Actions | ours only |

## gemma4.jsonl

Six cases written for this benchmark: a single tool with a unit, a time, a number with
codes, one tool picked out of three, a question that needs no tool, and a relative date
the model must resolve from the system message.

## mobile_actions.jsonl

Gallery's Mobile Actions task, ported: the seven functions (turnOnFlashlight,
turnOffFlashlight, createContact, sendEmail, showLocationOnMap, openWifiSettings,
createCalendarEvent) with their descriptions and parameters, and the task's system
prompt, are taken from Google AI Edge Gallery 1.0.25
(`customtasks/mobileactions/MobileActionsTools.kt` and `MobileActionsTask.kt`,
Copyright 2025 Google LLC, Apache License 2.0), converted to the OpenAI tool format.
The date in the system prompt is fixed (2026-12-17T10:00:00, a Thursday) so the answers
do not depend on the day of the run. The eight requests are ours.

These run on our side only. Google's Mobile Actions model
(`litert-community/functiongemma-270m-ft-mobile-actions`, the `.litertlm` Gallery
downloads) is gated on Hugging Face (`"gated": "auto"`: it needs an account that has
accepted the terms), and this benchmark downloads nothing that needs an account, so
Google's side has no Mobile Actions row. Ours is `functiongemma-270m-mobile-actions`
from the CAVS DB repository. Tiny Garden (`functiongemma-270m-ft-tiny-garden`) is gated
the same way and has no cases here.
