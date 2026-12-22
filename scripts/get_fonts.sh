#!/usr/bin/env bash
# Puts Google Fonts inside the app at build time, so they work offline.
set -u
OUT=app/src/main/assets/fonts
mkdir -p "$OUT"

FONTS=(
  "Roboto" "Open Sans" "Montserrat" "Poppins" "Lato" "Inter" "Nunito" "Raleway" "Ubuntu"
  "Work Sans" "Rubik" "Quicksand" "Josefin Sans" "Barlow" "Comfortaa"
  "Playfair Display" "Merriweather" "Lora" "Cormorant Garamond" "Libre Baskerville"
  "Crimson Text" "EB Garamond" "DM Serif Display" "Abril Fatface" "Bitter" "Cinzel"
  "Bebas Neue" "Anton" "Oswald" "Archivo Black" "Russo One" "Staatliches" "Teko" "Fjalla One"
  "Alfa Slab One" "Titan One" "Luckiest Guy" "Righteous" "Bungee" "Black Ops One"
  "Sigmar One" "Rubik Mono One" "Shrikhand"
  "Lobster" "Pacifico" "Bangers" "Fredoka" "Chewy" "Creepster" "Monoton" "Orbitron"
  "Press Start 2P" "Special Elite" "Cabin Sketch"
  "Dancing Script" "Caveat" "Satisfy" "Great Vibes" "Sacramento" "Kaushan Script" "Yellowtail"
  "Courgette" "Permanent Marker" "Indie Flower" "Shadows Into Light" "Amatic SC" "Rock Salt"
  "Homemade Apple" "Gloria Hallelujah" "Patrick Hand" "Architects Daughter"
  "Roboto Mono" "Source Code Pro" "Space Mono" "VT323"
  "Hind" "Mukta" "Kalam" "Yatra One" "Rozha One"
)

for name in "${FONTS[@]}"; do
  url=$(curl -fsSL --retry 3 "https://fonts.googleapis.com/css2?family=${name// /+}" \
        | grep -o 'https://[^)]*\.ttf' | head -n 1)
  if [ -n "$url" ] && curl -fsSL --retry 3 "$url" -o "$OUT/$name.ttf"; then
    echo "ok   $name"
  else
    echo "::warning::Could not download font: $name"
  fi
done

echo "Fonts in app: $(ls "$OUT" | wc -l)"
