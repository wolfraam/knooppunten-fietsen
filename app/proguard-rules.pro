# R8-regels voor de release-build. MapLibre, Room, OkHttp en AboutLibraries leveren hun eigen
# regels mee; hier staat alleen wat de app zelf nodig heeft.

# Regelnummers in crashrapporten (Play Console) leesbaar houden.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
