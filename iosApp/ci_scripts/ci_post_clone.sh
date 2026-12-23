#!/bin/sh
# Xcode Cloud : lancé juste après le clone du dépôt, avant la construction.
# Une phase du projet Xcode lance Gradle (framework Kotlin), et ces machines n'ont pas de Java.
#
# Le rapport affiché sur GitHub ne donne que le code de sortie :
#   10 une icône n'est pas une image (pointeur Git LFS)   11 installation de Java impossible
#   12 Java installé mais introuvable                     13 Gradle ne démarre pas
#   14 réglages de signature non remplacés

# Le script modifie le projet Xcode du clone : jamais sur un poste de travail.
depot="${CI_PRIMARY_REPOSITORY_PATH:?script réservé à Xcode Cloud}"
version_java=21 # la même que .github/actions/setup-build

echo "Icônes de l'application"
for icone in "$depot"/iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/*.png; do
  signature="$(head -c 4 "$icone" | od -An -tx1 | tr -d ' \n')"
  if [ "$signature" != "89504e47" ]; then
    echo "Pas une image PNG : $icone (voir .gitattributes)"
    exit 10
  fi
done

# Xcode Cloud demande la signature automatique. Le projet garde la signature manuelle (profil 0726prof), utilisée pour
# publier depuis un Mac : elle n'est remplacée que dans ce clone.
echo "Signature automatique"
projet="$depot/iosApp/iosApp.xcodeproj/project.pbxproj"
LC_ALL=C sed -E \
  -e 's/(CODE_SIGN_STYLE = )Manual;/\1Automatic;/' \
  -e 's/^([[:space:]]*"?CODE_SIGN_IDENTITY(\[[^]]*\])?"? = ).*;$/\1"Apple Development";/' \
  -e 's/^([[:space:]]*"?PROVISIONING_PROFILE_SPECIFIER(\[[^]]*\])?"? = ).*;$/\1"";/' \
  "$projet" > "$projet.ci" && mv "$projet.ci" "$projet" || exit 14
if grep -q "CODE_SIGN_STYLE = Manual" "$projet"; then exit 14; fi

echo "Installation de Java $version_java"
export HOMEBREW_NO_AUTO_UPDATE=1
export HOMEBREW_NO_INSTALL_CLEANUP=1
brew install "openjdk@$version_java" || { sleep 15; brew install "openjdk@$version_java"; } || exit 11
jdk="$(brew --prefix "openjdk@$version_java")/libexec/openjdk.jdk"

# Homebrew ne déclare pas ce JDK au système : sans ce lien, /usr/bin/java, qu'appelle gradlew, ne le trouve pas.
mkdir -p "$HOME/Library/Java/JavaVirtualMachines"
ln -sfn "$jdk" "$HOME/Library/Java/JavaVirtualMachines/openjdk-$version_java.jdk"
unset JAVA_HOME
/usr/bin/java -version || exit 12

# Mémoire réduite : gradle.properties du projet demande 8 Go pour Gradle et 8 Go pour Kotlin.
mkdir -p "$HOME/.gradle"
cat > "$HOME/.gradle/gradle.properties" <<PROPS
org.gradle.java.home=$jdk/Contents/Home
org.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g -XX:+UseG1GC -Dfile.encoding=UTF-8
kotlin.daemon.jvmargs=-Xmx3g -XX:+UseG1GC
org.gradle.workers.max=2
PROPS

cd "$depot" && ./gradlew --version || exit 13
