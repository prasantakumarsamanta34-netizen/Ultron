# Ultron Assistant — Biodata/Resume integration

इस update में existing project (`com.ultron.assistant`) के अंदर native Kotlin/Android UI से document photo और PDF styling जोड़ी गई है।

## बदलाव
- Resume और Biodata के Preview/Edit dialog में **Add profile photo / Change photo** विकल्प।
- Android document picker से image चुनना; URI preference में सेव होती है ताकि draft दोबारा खोलने पर फोटो reference रहे।
- Resume/Biodata PDF के पहले पेज पर navy + cyan modern header और चुनी गई profile image का rounded crop।
- Existing guided questions, edit/save draft और PDF export flow को बरकरार रखा गया है।
- Application ID/package name नहीं बदला।

## उपयोग
1. Tools → Resume / CV या Biodata खोलें और details भरें।
2. Preview/Edit में **Add profile photo** चुनें।
3. Save edits या Export PDF दबाएँ; PDF save location चुनें।

## Build status
यह source update किया गया है, लेकिन इस environment में Android SDK/Gradle build tool उपलब्ध न होने से APK compile/test verify नहीं किया जा सका। Android Studio/AndroidIDE में खोलकर build करें। अगर कोई compile error आए तो पूरा error log भेजें।
