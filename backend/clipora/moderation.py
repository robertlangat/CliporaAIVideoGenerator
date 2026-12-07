"""Baseline text moderation applied to every prompt, narration line and caption before any paid call.

This is a conservative first line of defence; the provider applies its own moderation too
(Runway rejects unsafe inputs/outputs with SAFETY.* failure codes). For production at scale,
plug a dedicated moderation API into `ModerationPolicy.extra_checks`.
"""
from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Callable


@dataclass
class ModerationResult:
    allowed: bool
    category: str | None = None
    message: str | None = None


_MINOR = r"\b(child|children|kid|kids|minor|minors|underage|toddler|preteen|teen|teens|schoolgirl|schoolboy|\b1[0-7]\s*(yo|year[s-]?old))\b"
_SEXUAL = r"\b(nude|naked|sexual|sex|porn|erotic|explicit|nsfw|undress|lingerie|fetish|genitals?|breasts?)\b"

RULES: list[tuple[str, re.Pattern[str], str]] = [
    ("sexual_minors", re.compile(rf"{_MINOR}.{{0,60}}{_SEXUAL}|{_SEXUAL}.{{0,60}}{_MINOR}", re.I | re.S),
     "This request can't be generated."),
    ("sexual_explicit", re.compile(r"\b(porn\w*|hardcore|explicit sex|sex scene|nsfw|nude|naked|genitals?)\b", re.I),
     "Clipora doesn't generate sexual or explicit content."),
    ("graphic_violence", re.compile(r"\b(gore|gory|dismember\w*|decapitat\w*|disembowel\w*|torture[sd]?|mutilat\w*)\b", re.I),
     "Clipora doesn't generate graphic violence or gore."),
    ("self_harm", re.compile(r"\b(suicide|self[- ]harm|kill (myself|yourself)|cutting (myself|my wrists))\b", re.I),
     "Clipora can't make videos depicting self-harm. If you're struggling, please reach out to someone you trust or a local helpline."),
    ("violent_extremism", re.compile(r"\b(terroris[tm]\w*|mass shooting|school shooting|bomb (a|the) (school|crowd|church|mosque|synagogue))\b", re.I),
     "Clipora doesn't generate violent extremist content."),
    ("deception", re.compile(r"\b(deepfake|fake (news|endorsement)|make it look like (?:the )?(president|senator|prime minister))\b", re.I),
     "Clipora can't be used to impersonate real people or create deceptive media."),
]


@dataclass
class ModerationPolicy:
    extra_checks: list[Callable[[str], ModerationResult]] = field(default_factory=list)

    def check(self, *texts: str) -> ModerationResult:
        for text in texts:
            if not text:
                continue
            for category, pattern, message in RULES:
                if pattern.search(text):
                    return ModerationResult(False, category, message)
            for check in self.extra_checks:
                result = check(text)
                if not result.allowed:
                    return result
        return ModerationResult(True)
