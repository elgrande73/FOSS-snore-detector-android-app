# One night, one chart

How Snore Detector sees a night. Every screen follows these rules, in every recording mode. If something needs an exception, this page changes first.

## A night

A night is everything that was monitored between evening and morning, with all its interruptions. Every moment of it is exactly one of these:

- **Snoring**: an episode, from its first to its last snore.
- **No snoring**: the app listened, and there was no episode.
- **Not monitored**, with the reason: paused for media, paused for a call, switched off for a while, no sound from the microphone, the app was not running, or [deleted](#deleting).

So all durations add up, and every screen shows the same ones.

What a night was like is said by the time with snoring, its share of the night and the longest episode. The number of episodes depends more on when one is over than on the snoring, so it is only in the analysis and in the table.

## An episode

1. A sound is *like a snore* if it is loud enough and sounds like one. These are the criteria loudness and likeness.
2. Such sounds belong together as long as each of them starts within 10 seconds of the one before. That is one breath, or two slow ones.
3. They are snoring as soon as enough similar ones follow each other, usually three. That is the criterion repetition. Then all of them are snores, also those before and after.
4. An episode is over when no snore came for 30 seconds. After a shorter break it goes on, and whatever is like a snore in between is a snore too.

Who judges the likeness and the repetition, the user can choose. See [Who listens](#who-listens). The same is true for what is loud enough, enough like a snore, repeated often enough, and how long a break can be. See [One set of settings](#one-set-of-settings).

An episode has one start and one end: the start of its first and the end of its last snore. Its colour, its duration, the score and its recording all use them. The recording has one more second on both sides, so that no sound is cut off.

Ten seconds or more without a snore are a *break*. The analysis shows breaks lighter than the rest of the episode, and says how many there were and how long the longest one was. It doesn't say why, because the sound alone can't tell.

Whenever the app stops listening, the episode ends. No episode goes on after a pause.

Whenever the app starts to listen, the first second only shows how the room sounds, and no sound begins in it. Many microphones start with silence, a click or by fading in. That is not a sound of the night and never counts as a snore.

This is one function in the code (`findEpisodes`), for the night that is going on as well as for a night that is over. It works with tenths of a second, as sounds are stored, so both find the same.

## One set of settings

Every sound of a night is stored with what was measured: how loud it was, how much it was like a snore and how often it was repeated, by everybody who [listened](#who-listens). That never changes. What counted as snoring follows from it and from the settings.

1. There is one set of settings for all nights. Dashboard, History, Stats and what is exported all count with the settings in use, and so do the nights to come.
2. Other settings can be *tried*: with the sliders in Settings, with those in the analysis of a night, and with what the setup test suggests. All three show the same tried settings, also after changing the tab. Nothing else changes yet.
3. "Apply" puts the tried settings to use. All nights are counted again, and "Undo" takes that back. "Reset" goes back to the settings in use.
4. The setup test uses the settings that are shown. If one changes afterwards, its result follows, because its sounds are like those of a very short night.
5. A night that is going on is counted as a whole when it ends.

So nights can be compared with each other, whenever the settings were changed, and going back to former settings brings back the former results. Only the nights of version 1 stay as they are, because their sounds were not stored.

All other settings take effect at once. They only say what happens from now on.

Whoever says about an episode that it [was no snoring](#deleting) is right, whatever the settings are. That is stored as a time in which nothing counts.

## Who listens

Every sound has to be judged: how much is it like a snore, and how often is it repeated? The user chooses who does that:

- **Classic**: fixed rules. They explain every decision and need no download.
- **Classic with AI**: Classic and a neural network (AI). The network counts twice, Classic once.
- **AI**: only the neural network.

"Classic with AI" is marked as recommended, because it made the fewest mistakes in the tests. AI alone is below "Fine-tuning", because coughing or a purring cat can fool it.

On the screens the network is called "AI", because "network" could be mistaken for the internet.

1. The choice only changes two criteria, likeness and repetition. Loudness, the limits, the presets, episodes, charts and recordings are the same for all three.
2. The likeness of the network is its score for snoring, turned into a percentage with which the presets mean the same as with Classic. Its repetition is how many sounds in a row it takes for snoring, each beginning within 10 seconds of the one before. Classic counts sounds that are alike in tone and length.
3. Classic with AI is (2 × network + Classic) / 3, for the likeness and for the repetition. It is rounded down, so that no sound reaches a limit that it has missed.
4. As long as the model is on the phone, both listen, whatever is chosen, and every sound keeps both opinions. So the choice is one of the settings for all nights: it can be tried, applied and undone, and all nights are counted again.
5. The analysis shows both opinions for every sound, and how much snoring each of the three finds in that night. That is how people find out what fits them.
6. If a sound is not enough like a snore and the network clearly hears something else, the reason says what it sounds like: talking, breathing, coughing or sneezing, steady noise, or movement. Each of these words has its own limit, at which it was right in about four of five cases in tests. Otherwise the reason stays as it is, and with Classic it is always the one of its rules. There is no word for animals, because the network can take quiet snoring for a purring cat. The words only explain. They never decide whether a sound counts.

As long as the model is on the phone, the network hears every night, whatever is recorded. It has not heard the nights from before, and those in which it did not work.

1. Every session has one judge. It is the chosen one if the network heard at least nine of ten sounds. Then Classic only judges the few that are missing. Otherwise Classic judges all of them, so that no session is measured in two ways.
2. In History, every night says who judged it and what was recorded of it, for example: Judged by "Classic with AI", whole night recorded. If its sessions differ, it names everybody who judged, and once it is open, every session with its time. The dashboard only says so if it was not the chosen one. As long as the AI plays no role on a phone, only the recording is mentioned. A session without a single sound is left out, because there was nothing to judge.
3. The network can still listen to a session that was recorded as a whole. After that it is a session like any other. See [Checking older nights](#checking-older-nights).
4. If only episodes were recorded, the night stays with Classic. The network could only take snoring away, but not find what was missed. In a test night with 26 minutes of light snoring, 11 would have been left of the 19 that Classic had found. From the recording of the whole night, it finds 22.
5. The app says this before it matters: where people choose what is recorded, before they load the model, and after "Apply". The settings show how many nights the network has heard, how many it can still listen to, and how many stay with Classic.
6. While monitoring, the dashboard says who is listening. The AI is only named while it really listens. If it should but doesn't, that is said as well.
7. Stats use all nights, in every chart, average and comparison. If only some of the nights that are compared were judged by Classic alone, one sentence says how many, and that Classic can find less snoring. It is there once, where it matters first. With Classic there is no such sentence, because Classic has heard every night.

The model is one file, and it is always the same one, because other networks need the sound prepared in other ways.

1. The browser loads it, and the user chooses it in the app. So the app needs no internet permission. The app checks that it is the right file, and measures how long this phone needs for a night.
2. How loudly a phone records must not matter. So the sound for the network is first brought to the same level, measured by the room.
3. Without the model the choice stays, Classic judges, and the dashboard says that the model is missing. If the model is removed, the opinions it has given stay.

### Checking older nights

On the screens the AI *checks* older nights, because people *listen* to recordings. "Apply" starts this, because whoever chooses "Classic with AI" or "AI" wants it for all nights. It can be stopped and started again.

1. It needs the charger. Without power it waits, says so, and goes on by itself when the phone is charging again.
2. What was heard is stored once a minute. So it goes on from there after Android has ended it, after the app was closed and after the phone was restarted. Only after "Force stop" Android waits until the app is opened again.
3. A night that is being measured comes first. Both can go on at the same time, because most phones only charge at night, but the network always listens to the sounds of this night before it goes on with an older one. Monitoring is never switched off for it.
4. The dashboard and the settings say how much is done, in percent of all there is to do.
5. How long it still takes is only said after it was measured in this work, because in the background a phone is several times slower than while somebody uses it. Before that, the app only says how many nights there are and how much was recorded of them.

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

The recording mode decides what can be played, and whether the network can still listen to a night that it has [not heard](#who-listens). Nothing else depends on it.

A recording belongs to a time, not to an episode. So it stays when the settings change, and what can be heard of an episode is what was recorded in its time.

A new installation records whole nights and keeps them for a week, because Classic judges at first and only then the network can still listen to them later. Nothing else changes this setting: no update, and no other choice of who listens.

| Recordings | Snoring | No snoring | Not monitored |
| :--- | :--- | :--- | :--- |
| Only episodes | all of it, with the settings of that night | nothing | nothing |
| Whole nights | all of it | all of it | nothing |
| Nothing | nothing | nothing | nothing |

With other settings, an episode can be longer than what was recorded, or have no recording. And time that does not count any more can still be heard.

What was recorded of a night is read from what is there: the whole night, only episodes, a part of it, or nothing. So it is still true after recordings were deleted or came from a backup.

A backup has what the user chooses: no recordings, what can be heard of every episode, or everything, including whole nights. Each choice says how large it is. With the second one, an episode of a whole night becomes a recording of its own.

## Deleting

Whoever deletes something chooses what. It is the same choice for an episode, for time without snoring, for a [marked part](#marking-a-part) and for everything that is ticked in the list.

| Choice | The recording | The entry | Its time |
| :--- | :--- | :--- | :--- |
| Only the recording | is gone | stays, with all its values | counts as before |
| Recording and entry | is gone | is gone | not monitored (deleted), counts nowhere |
| It was no snoring | stays | becomes time without snoring | counts as time without snoring |

The last one is only there for episodes. It corrects a false alarm and deletes nothing.

1. With the entry, everything goes that was noted about this time: every sound, how loud the room was, and [notes](#notes). That can't be undone. All numbers, charts and statistics follow at once.
2. Next to a part that was deleted, everything stays what it was until the night is counted again, for example with other settings. So the rest of an episode is still snoring, unless no snore is left in it.
3. Whole sessions and nights disappear completely, as if they had never been. So does a night of which nothing else is left.
4. The night that is going on can only be deleted when it is over.
5. The recording goes first, and then the entry. So nothing that seems to be deleted can still be heard, and it also works when the phone is full. If something can't be deleted, it stays, and the app says so.

## Playing

A recording only plays while it is on the screen. So nobody has to wonder where a sound comes from, and nothing has to be shown outside of the app.

1. Playing pauses when the app is left, when the screen is switched off and when another tab is chosen. While something plays, the screen stays on by itself.
2. The play line stays where it is. Nothing starts by itself, and nothing asks. Whoever comes back finds History as it was, and playing goes on from the line, in Autoplay too.
3. If something newer was measured in the meantime, History begins with that. Choosing History again also leads to the newest night, and back from an analysis.
4. When monitoring starts, playing pauses, because the app must not listen to itself.
5. A call, another player and unplugged headphones pause it too.

Playing skips what was not recorded.

### How loud it plays

A phone records snoring 25 to 40 dB weaker than music is, because it lies in a quiet room and not in a studio. So its recordings are raised when they are played, shared or saved.

1. The recording itself stays as the microphone heard it, also in a backup. What the network hears and every dB in the app come from that.
2. The room is raised until it is a soft hiss, at most by 40 dB, and everything else goes with it. Only what would get too loud is raised less, slowly and a few seconds before it comes.
3. So snoring still sounds louder than breathing, and strong snoring louder than light snoring. How loud it really was is only said by the dB.

## The chart

A night is one chart from its start to its end. The height shows how loud it was, the colour what it was. It looks like the waveform of a recording but needs none: how loud every sound was is always stored. So it looks the same in every recording mode.

- **Dashboard**: the last night.
- **History**: every night with its judge and its recording, as a chart or as a list. The list has the same entries for screen readers and keyboards, and for selecting several.
- **Analysis**: why a sound counted or not, and what other settings would find.

A tap selects what is there, or the nearest episode, because most of them are thinner than a finger. What can be done with it is right below the chart: play, analyse, share, save, note or delete it.

The arrows lead to the next section of the same kind: from episode to episode, or from one time without snoring to the next. The legend says which kind that is, and a tap on another kind in it changes that. In the list, the filter does the same.

What is selected is always what the play line stands at. There is only one play line in the app, so the dashboard, History and the analysis show the same moment, and nothing can get out of step.

### Marking a part

"Mark a part" puts two borders into the chart, at first around what is selected. They can be dragged, or moved by a second with buttons. It is the same in every chart: dashboard, History and analysis.

What is framed is what is played, shared, saved and deleted. That is true with borders and without them, so nobody has to guess what a button is about.

## What is shown first

Every place shows what most people want to know. "Details" opens the rest, right there. So there is one app for everybody, and no switch between a simple and an expert view.

| Place | Always there | Below "Details" |
| :--- | :--- | :--- |
| A night, on the dashboard and in History | how much snoring there was in how much time, the chart, the loudest snore, what was different | the longest episode, the strong ones, the score, the room, from when to when, and the selected section with everything that can be done with it |
| While monitoring | since when, who listens, a ring that moves with the sound, STOP | loudness and room in dB, snores and episodes, the last sound, the last two minutes, the microphone |
| Snore detection in Settings | Classic or Classic with AI, three presets | called "Fine-tuning", because there it changes something: AI alone, the three limits, the end of an episode |

1. What somebody opens stays open, also after a restart, and what is closed stays closed. The dashboard and History share this, because they show the same night.
2. A new installation begins with everything closed. Whoever updates begins with everything open, so nobody misses something.
3. A tap in a chart opens the details with exactly that part selected.
4. Opening and closing only changes what is on the screen. What plays goes on, and what is tried stays tried. Only a marked part and an enlarged chart go back to the whole night, because the way back is below "Details".
5. If something folded is not at its default, its heading says so.
6. Never folded: a microphone without sound, another microphone than the chosen one, a night that was interrupted, long gaps, a room that was too loud, an AI that is missing or has stopped, settings that are not applied yet, and [what the app can't tell](#what-the-app-cant-tell).
7. There is one hint at a time, problems first. "Not now" is final.

## What the app can't tell

The app hears sounds. It can't tell whether somebody is healthy, and it must never look as if it could.

1. A night without snoring is never called a good or a healthy one. Below each of them is the same sentence: that this doesn't rule out sleep apnea, what the warning signs are, and when to see a doctor. It is on the dashboard, in History and in the analysis, and a shorter one is in the notification.
2. That sentence is always the same. No measured value brings it up or changes it.
3. There is no praise, no green and no check mark for a quiet night, and no word, score or colour that calls a night healthy or ill.
4. What may help against snoring is something to try. A difference between nights doesn't prove what caused it.

## What the colours mean

1. One colour is for snoring and for nothing else, in the chart, in the list and while monitoring. Time without snoring is grey, and what was not monitored is hatched.
2. Red is for problems and for deleting, and amber takes its place in the dark. Starting and stopping are neither.
3. No colour is alone. Snoring is also higher in the chart, and every problem has words.
4. A new installation has the colours of the app's icon. The colours of the wallpaper can be chosen instead, and whoever had them keeps them. The colour for snoring is the same with both.

## What was heard without snoring

Every time without snoring says what was heard in it, in the list as well as below the chart.

1. First comes what the network [recognizes](#who-listens): talking, breathing, coughing or sneezing, steady noise, movement. All of them are named, the longest first.
2. If it recognizes nothing, it is the reason that fits most of what was heard: too quiet, like a voice, unlike a snore, or single sounds.
3. If nothing stood out from the room, it was silent.

## Notes

Every episode and every time without snoring can have a note, to find it again. It is one short text. Commas make several labels of it.

1. Like a recording, a note belongs to a time. So it stays when the settings change, and it is shown at the entry that has most of its time.
2. The list only shows a small sign next to such an entry. The text is there when the entry is open, and below the chart.
3. One text field finds notes and [what was heard](#what-was-heard-without-snoring). Below it are the most common ones, to choose them with a tap. All of that is behind one button, so nobody sees it who doesn't look for something.

## The newest first

People want to know about their last night first. So the newest is at the top of every list: nights, the sessions and the entries of a night, problems, and the rows of an exported table.

Only charts are different. In them, time runs from left to right. So playing in a chart goes on with what came next in the night, while Autoplay goes through the list from top to bottom.

## Selecting and exporting

In the list, several entries can be ticked, to export or to delete them.

1. Every episode and every time without snoring can be ticked. A session or a night is ticked with all its entries that are shown.
2. What is ticked is exported, and nothing else. Every entry is a row in the table, and what was recorded of it is a file whose name says when it was and whether it was snoring. If nothing is ticked, all episodes are exported.
3. A [marked part](#marking-a-part) is saved as one file. So the borders can also be around a whole night.
4. A saved file has what can be heard, one piece after the other. What was not recorded is left out, as in playing.
5. What is ticked can also be [deleted](#deleting).
