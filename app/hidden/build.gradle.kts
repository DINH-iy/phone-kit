// Classes that every Android phone has, but that are left out of what apps can build with. Only the outside, and only to
// build with: nothing of this ends up in the app.
plugins { `java-library` }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
