# Offline voice guidance (experimental foreground mode)

The existing debug voice and GPS feature flags must both be enabled.
The user explicitly enables live audio during an active offline session.
There is no background location or speech service. The opt-in is reset
when the session ends or the selected route changes. Pause, background,
mute, uncertainty, route retirement and stale samples stop pending speech.

The candidate scheduler uses native maneuver shape indices and checks
their order and point alignment. It only announces an early, approximate
left/right turn when the route geometry corroborates the engine's turn
direction. A local road ambiguity index must be active. A fresh fix with
reported accuracy of at most 15 metres, reliable heading consistent with
the route and two increasing samples are required. The maneuver must be
35–120 metres ahead and at least three reported accuracy radii away.
Unsupported intermediate maneuvers are never skipped to announce a later
turn. Each cue is issued once per route, with an eight-second minimum
interval between directional cues. The app can also announce rerouting
and probable geometric route end; neither proves actual arrival or
street identity. The text is retained while its cue is current.

Android TTS is restricted to installed Persian voices that declare no
network requirement (see [Android embedded voice contract](https://developer.android.com/reference/android/speech/tts/TextToSpeech.Engine)).
The voice service is discovered through the narrow TTS manifest query.
The platform's voice metadata is a capability declaration, not independent
verification of a third-party engine's network behavior. There is no cloud voice fallback, synthesized audio
cache or raw position sent to the speech engine. TTS receives only fixed
Persian phrases, not street names or coordinates. Audio focus is transient
and released after completion or cancellation; focus loss stops speech.
Volume is per utterance and zero mutes without changing device volume.
A 250 ms eligibility guard checks that the cue remains current even
while the voice is initializing or speaking. There is a 15-second
utterance lifetime limit. A missing voice leaves text available.

The engine's native maneuver contract does not independently establish
right-hand driving or the actual driven street. This feature therefore
does not announce exact turn-now commands, U-turns, lane changes or
roundabout exit numbers in live mode. Those and continuously qualified
graph matching require further evidence. Pre-departure review remains
available. No phone speaker or physical driving test has been performed.

Unit tests exercise approach evidence, conflicting direction, missing road
context, stale/retired cues, and rerouting. The disconnected emulator
replays synthetic samples along a real pinned native route using the
local road ambiguity index, and exercises the actual TTS
initialization/fallback path. A terminal TTS
callback is not proof of audible Persian output on physical hardware.
