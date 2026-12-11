# Droidippy game corpus (not vendored)

Upstream godip keeps `games.tar.bz2` (10.7 MB) here. The vendored copy drops it because the
repository limits committed files to 5 MB. To run `TestDroidippyGames` on the corpus, unpack
the archive from the upstream clone into this directory:

    tar -xjf <godip-clone>/variants/classical/droidippy/games/games.tar.bz2 -C .

Do not commit the unpacked `game_<n>.txt` files.
