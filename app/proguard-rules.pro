# The JavaScript bridge used by the bundled settings pages must keep its method names.
-keepclassmembers class io.github.raashid07.knotlocate.LocalWebActivity$Native {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
