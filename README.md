# <img src="assets/icone/cartes-cadeaux.svg" width="40" align="center" alt=""> Cartes cadeaux

[![GitHub release](https://img.shields.io/github/release/Micka41/cartes-cadeaux.svg)](https://github.com/Micka41/cartes-cadeaux/releases)
[![Téléchargements](https://img.shields.io/github/downloads/Micka41/cartes-cadeaux/total.svg?label=t%C3%A9l%C3%A9chargements)](https://github.com/Micka41/cartes-cadeaux/releases)
[![Maintenance](https://img.shields.io/maintenance/yes/2027.svg)](https://github.com/Micka41/cartes-cadeaux)
[![GitHub license](https://img.shields.io/github/license/Micka41/cartes-cadeaux.svg)](https://github.com/Micka41/cartes-cadeaux/blob/main/LICENSE)
[![GitHub issues](https://img.shields.io/github/issues/Micka41/cartes-cadeaux.svg)](https://github.com/Micka41/cartes-cadeaux/issues)
[![GitHub stars](https://img.shields.io/github/stars/Micka41/cartes-cadeaux.svg)](https://github.com/Micka41/cartes-cadeaux/stargazers)
[![Construire](https://github.com/Micka41/cartes-cadeaux/actions/workflows/apk.yml/badge.svg)](https://github.com/Micka41/cartes-cadeaux/actions/workflows/apk.yml)

[<img alt="Buy Me A Coffee" src="https://cdn.buymeacoffee.com/buttons/v2/default-yellow.png" height="40">](https://www.buymeacoffee.com/micka41 "Buy Me A Coffee") [<img style="background:#ccc;border-radius:10px" alt="PayPal" src="https://www.paypalobjects.com/paypal-ui/logos/svg/paypal-color.svg" width="200" height="40px" />](https://paypal.me/mpicaud41)

Application Android (11 et plus) pour garder ses cartes cadeaux : code-barres ou QR code, clé de validation, solde, date limite.

- Ajout par scan, par image ou PDF (y compris via « Partager »), ou par saisie du numéro
- Acheteur de la carte, avec suggestion des noms déjà saisis et recherche
- Achats datés, saisis par la dépense ou par le nouveau solde, avec le nom de la personne qui a payé
- PDF : enseigne, montant, date limite et clé recherchés dans le texte, à vérifier avant d'enregistrer (Android 15, ou 11 à 14 à jour)
- PDF contenant plusieurs cartes : import en une seule fois
- Type de code repris de la dernière carte de la même enseigne
- Logo par enseigne, choisi et recadré depuis une image du téléphone, inclus dans la sauvegarde
- Synchro entre appareils par dossier partagé, sans permission Internet
- Données chiffrées sur le téléphone, ouverture par empreinte, aucune permission Internet
- Sauvegarde chiffrée par mot de passe (menu ⋮)

## Première publication

```bash
gh repo create cartes-cadeaux --private
git init -b main && git add . && git commit -m "Première version"
git remote add origin "https://github.com/$(gh api user -q .login)/cartes-cadeaux.git"
gh auth setup-git
git push -u origin main
./signature.sh
git tag 2026.12.1 && git push origin 2026.12.1
```

GitHub lance les tests, compile l'APK et le publie dans « Releases ».

## Versions suivantes

Pousser un nouveau tag `année.mois.itération`. L'APK s'installe par-dessus l'ancien et conserve les cartes.

## Synchro entre appareils

Chaque appareil doit être sous Android 11 ou plus.

1. Installer Syncthing-Fork (F-Droid) sur chaque appareil et l'exclure de l'optimisation de batterie.
2. Dans Syncthing, associer les appareils et partager un dossier dédié, par exemple `CartesCadeaux`, en mode « Envoi et réception ».
3. Dans l'application, menu ⋮ puis « Synchronisation » : saisir un mot de passe, le même partout, puis choisir ce dossier.

Fonctionnement :

- Chaque appareil écrit uniquement son fichier `cartes-xxxxxxxx.sync`, chiffré (AES-256-GCM), et lit ceux des autres.
- Le dossier est relu à l'ouverture, puis toutes les 15 secondes tant que l'application est affichée.
- Pour chaque champ, la modification la plus récente l'emporte. Les achats s'additionnent. Une suppression s'applique partout.
- Un appareil hors ligne peut afficher un solde en retard.

La synchro ne remplace pas la sauvegarde : une carte supprimée par erreur l'est sur tous les appareils.

## Sauvegarde

Désinstaller l'application efface les cartes, et la sauvegarde automatique d'Android ne les copie pas.
Exporter une sauvegarde après chaque ajout important, et avant de changer de téléphone.
