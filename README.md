# Server Console (Fabric, Minecraft 26.2)

A plain black screen with white text. Press the key (default: ` , the backtick key) while in a world or on a server.
Change it in Options > Controls > Key Binds > Server Console.

Pages: Info and Plugins. Click the underlined seed (or its [Copy] link) to copy it.
The IP is hidden behind dots until you hover over it; hovering shows it and lets you copy it.
Click [more] next to Players online / Opped players to see the names (online names are clickable).
Search bar (top right): click it, type to filter, click a player to open the inspector (ping, gamemode, UUID).
Player position/distance/direction isn't shown: the server only ever sends your client the
locations of players inside your render/tracking distance, so there is nothing to read once a
player is "too far" - it's not something a client-side mod can fix.
Next to the search bar is a "Bypass Troll" on/off label. It's a plain cosmetic toggle only -
it is not wired to anything.
The boot screen plays once per server and always takes exactly 9 seconds; it can't be skipped
and there's no way to replay it.
Text size: change TEXT_SCALE at the top of ConsoleScreen.java (0.75 now, 1.0 = normal).

## Build the jar with GitHub
1. Make a new repository on github.com.
2. Upload EVERYTHING in this folder (including the hidden .github folder, gradle, src, gradlew, build.gradle...).
3. Open the Actions tab, wait for the green check, open the run, download "Artifacts".
4. Put the jar named servercon-1.0.0.jar (not the -sources one) in your mods folder with Fabric API.

## Note on Java
The build needs Java 25. gradle/gradle-daemon-jvm.properties makes Gradle use Java 25 on its own,
so an old workflow that says "Java 21" still builds. The included workflow already uses Java 25.
