# One night, one chart

How Snore Detector sees a night. Every screen follows these rules, in every recording mode. If something needs an exception, this page changes first.

## A night

A night is everything that was monitored between evening and morning, with all its interruptions. Every moment of it is exactly one of these:

- **Snoring**: an episode, from its first to its last snore.
- **No snoring**: the app listened, and there was no episode.
- **Not monitored**, with the reason: paused for media, paused for a call, switched off for a while, no sound from the microphone, or the app was not running.

So all durations add up, and every screen shows the same ones.

What a night was like is said by the time with snoring, its share of the night and the longest episode. The number of episodes depends more on when one is over than on the snoring, so it is only in the analysis and in the table.

## An episode

1. A sound is *like a snore* if it is loud enough and sounds like one. These are the criteria loudness and likeness.
2. Such sounds belong together as long as each of them starts within 10 seconds of the one before. That is one breath, or two slow ones.
3. They are snoring as soon as enough similar ones follow each other, usually three. That is the criterion repetition. Then all of them are snores, also those before and after.
4. An episode is over when no snore came for 30 seconds. After a shorter break it goes on, and whatever is like a snore in between is a snore too.

What is loud enough, enough like a snore, repeated often enough and how long a break can be, the user can choose. See [One set of settings](#one-set-of-settings).

An episode has one start and one end: the start of its first and the end of its last snore. Its colour, its duration, the score and its recording all use them. The recording has one more second on both sides, so that no sound is cut off.

Ten seconds or more without a snore are a *break*. The analysis shows breaks lighter than the rest of the episode, and says how many there were and how long the longest one was. It doesn't say why, because the sound alone can't tell.

Whenever the app stops listening, the episode ends. No episode goes on after a pause.

Whenever the app starts to listen, the first second only shows how the room sounds, and no sound begins in it. Many microphones start with silence, a click or by fading in. That is not a sound of the night and never counts as a snore.

This is one function in the code (`findEpisodes`), for the night that is going on as well as for a night that is over. It works with tenths of a second, as sounds are stored, so both find the same.

## One set of settings

Every sound of a night is stored with what was measured: how loud it was, how much it was like a snore and how often it was repeated. That never changes. What counted as snoring follows from it and from the settings.

1. There is one set of settings for all nights. Dashboard, History, Stats and what is exported all count with the settings in use, and so do the nights to come.
2. Other settings can be *tried*: with the sliders in Settings, with those in the analysis of a night, and with what the setup test suggests. All three show the same tried settings, also after changing the tab. Nothing else changes yet.
3. "Apply" puts the tried settings to use. All nights are counted again, and "Undo" takes that back. "Reset" goes back to the settings in use.
4. The setup test uses the settings that are shown. If one changes afterwards, its result follows, because its sounds are like those of a very short night.
5. A night that is going on is counted as a whole when it ends.

So nights can be compared with each other, whenever the settings were changed, and going back to former settings brings back the former results. Only the nights of version 1 stay as they are, because their sounds were not stored.

All other settings take effect at once. They only say what happens from now on.

Deleting an episode says "this was no snoring". That is stored as a time in which nothing counts, whatever the settings are.

## How loud it was

The room is what is always there: the quietest moments of the last 25 seconds. A fan becomes part of it. Snoring doesn't, because it is quiet between two breaths.

1. A sound counts by how much louder than the room it is, not by its dB. So the same limit fits every room and every phone, although a phone can be off by about 5 dB.
2. Every chart of the loudness shows dB. The room is its ground, and the limit is above it and goes with it.
3. Whatever says how loud a sound was says both: "45 dB, 12 dB above the room (33 dB)". The numbers add up as they are shown.
4. In a loud room, faint snores are missed. So every night says how loud the room was, and when it was too loud: from 46 dB on, for ten minutes or more.

## A pause

The app pauses while media plays, if the user wants that, and during calls: phone calls from the ringing on, and calls in other apps.

1. A pause switches the microphone off. So nothing is measured, counted or recorded, in every recording mode, and the time is not monitored.
2. Monitoring goes on by itself 5 seconds after the media or the call has ended. Music has short breaks between two songs.
3. Every pause is kept, however short. Only a moment of less than 5 seconds without sound, for example while the microphone is opened again, belongs to what is around it.
4. What was heard right before or after a pause is a sound like any other, although the times of a pause are whole seconds and can cover its beginning.

Calls always pause, because Android gives the microphone to them, and other apps only get silence.

The words are the same everywhere. While it lasts, the dashboard and the notification say "Paused for a call". Later, the chart, the list and the analysis say "Not monitored, 4 min (paused for a call)". Pauses and what was switched off are intended, so they look neutral. Only problems are red: a microphone without sound, and an app that was not running.

## What can be heard

The recording mode only decides what can be played. Nothing else depends on it.

A recording belongs to a time, not to an episode. So it stays when the settings change, and what can be heard of an episode is what was recorded in its time.

| Recordings | Snoring | No snoring | Not monitored |
| :--- | :--- | :--- | :--- |
| Whole episodes | all of it, with the settings of that night | nothing | nothing |
| Whole nights | all of it | all of it | nothing |
| Nothing | nothing | nothing | nothing |

With other settings, an episode can be longer than what was recorded, or have no recording. And time that does not count any more can still be heard.

A backup has what the user chooses: no recordings, what can be heard of every episode, or everything, including whole nights. Each choice says how large it is. With the second one, an episode of a whole night becomes a recording of its own.

When an episode is deleted, its sound goes too. Only the recording of a whole night stays as it is.

## The chart

A night is one chart from its start to its end. The height shows how loud it was, the colour what it was. It looks like the waveform of a recording but needs none: how loud every sound was is always stored. So it looks the same in every recording mode.

- **Dashboard**: the last night.
- **History**: every night, the newest one first, as a chart or as a list. The list has the same entries for screen readers and keyboards, and for selecting several.
- **Analysis**: why a sound counted or not, and what other settings would find.

A tap selects what is there, or the nearest episode, because most of them are thinner than a finger. What can be done with it is right below the chart: play, analyse, share, save or delete it.

What is selected is always what the play line stands at. There is only one play line in the app, so the dashboard, History and the analysis show the same moment, and nothing can get out of step.

## Selecting and exporting

In the list, several entries can be ticked, to export or to delete them.

1. Every episode can be ticked, and time without snoring if it can be heard. A session or a night is ticked with all its entries that are shown.
2. What is ticked is exported, and nothing else. Every entry is a row in the table, and what was recorded of it is a file whose name says when it was and whether it was snoring. If nothing is ticked, all episodes are exported.
3. Episodes and whole sessions can be deleted. Time without snoring can't, because a night has every moment from its start to its end.
