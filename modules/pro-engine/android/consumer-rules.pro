# The native half of the depth runtime looks these classes up by name; without this rule the shrinker removes them and the portrait closes the app.
-keep class ai.onnxruntime.** { *; }
