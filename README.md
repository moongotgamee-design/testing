# Server Console (Fabric, Minecraft 26.2)

A plain black screen with white text. Press the key (default: ` , the backtick key) while in a world or on a server.
Change it in Options > Controls > Key Binds > Server Console.

Pages: Info and Plugins. Click the underlined IP or seed (or their [Copy] links) to copy them.
Click [more] next to Players online / Opped players to see the names (online names are clickable).
Search bar (top right): click it, type to filter, click a player to open the inspector (ping, gamemode, UUID, position, distance, direction).
The boot screen plays once per server; click to skip, or use the [Boot] tab to replay it.
Text size: change TEXT_SCALE at the top of ConsoleScreen.java (0.75 now, 1.0 = normal).

## Build the jar with GitHub
1. Make a new repository on github.com.
2. Upload EVERYTHING in this folder (including the hidden .github folder, gradle, src, gradlew, build.gradle...).
3. Open the Actions tab, wait for the green check, open the run, download "Artifacts".
4. Put the jar named servercon-1.0.0.jar (not the -sources one) in your mods folder with Fabric API.

## Note on Java
The build needs Java 25. gradle/gradle-daemon-jvm.properties makes Gradle use Java 25 on its own,
so an old workflow that says "Java 21" still builds. The included workflow already uses Java 25.
