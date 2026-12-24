#!/usr/bin/env bash
# Crée la clé de signature de l'APK et l'enregistre dans les secrets GitHub du dépôt.
set -euo pipefail

DIR="$HOME/.cles-android"
JKS="$DIR/cartes-cadeaux.jks"
PASS="$DIR/cartes-cadeaux.pass"

echo "1. Verification des outils"
for t in keytool gh openssl base64; do
  command -v "$t" >/dev/null || { echo "❌ $t manquant"; exit 1; }
done
gh repo view >/dev/null || { echo "❌ Depot GitHub introuvable : lancer gh repo create d'abord"; exit 1; }
echo "✅ Outils et depot OK"

echo "2. Cle de signature"
if [ -f "$JKS" ] && [ -f "$PASS" ]; then
  echo "✅ Cle existante conservee"
elif [ -f "$JKS" ]; then
  echo "❌ $JKS existe sans son mot de passe $PASS"; exit 1
else
  mkdir -p "$DIR"; chmod 700 "$DIR"
  [ -f "$PASS" ] || (umask 077; openssl rand -hex 24 > "$PASS")
  keytool -genkeypair -keystore "$JKS" -storetype PKCS12 -alias cartes-cadeaux \
    -keyalg RSA -keysize 4096 -validity 18250 -dname "CN=Cartes cadeaux" \
    -storepass:file "$PASS"
  chmod 600 "$JKS"
  echo "✅ Cle creee"
fi

echo "3. Secrets GitHub"
base64 -w0 "$JKS" | gh secret set KEYSTORE_BASE64
tr -d '\n' < "$PASS" | gh secret set KEYSTORE_PASSWORD
echo "✅ Secrets enregistres"

echo "Sauvegarder $DIR : sans cette cle, plus aucune mise a jour de l'application ne pourra s'installer."
