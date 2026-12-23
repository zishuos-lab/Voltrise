# Unused code is removed. Names stay readable, so an error report from a phone still makes sense
# and nothing that is found by name can break.
-dontobfuscate
# Shizuku starts this class by its full name in its own process, with either constructor.
-keep class dev.voltlog.s25.ShellReadings { *; }
-keep class dev.voltlog.s25.IReadings { *; }
-keep class dev.voltlog.s25.IReadings$* { *; }
