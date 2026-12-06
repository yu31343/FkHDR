# libxposed API 102 reads this exact name from META-INF/xposed/java_init.list.
# Keep its callbacks for framework reflection, but allow R8 to optimize their code.
-keep,allowoptimization class io.github.fkhdr.FkModule { *; }

# This launcher activity is also named by AndroidManifest.xml.
-keep,allowoptimization class io.github.fkhdr.ui.MainActivity { *; }
