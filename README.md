# Balance-Patches
Official Repository of the Mindustry game balancing channel, containing the in-game balance patches

# How To Use
Create a PR to the [![main](https://img.shields.io/badge/main-1f6feb?logo=git&logoColor=white)](https://github.com/Mindustry-Balancing/Balance-Patches/tree/main) branch of this repository with your balancing patches inside of the [![patches/](https://img.shields.io/badge/patches%2F-2da44e?logo=json&logoColor=white)](https://github.com/Mindustry-Balancing/Balance-Patches/tree/main/patches) directory

Ensure your patch has been tested ingame and that it works. There is limited verification that your patch will work as intended

# Good To Know
If you do not assign a category inside your balance patch, the automated branch will automatically assign it based on the root folder the patch is in.

Eg: `patches/silicon/sili.json` -> `category: silicon`

Nobody can commit to the [![automated](https://img.shields.io/badge/automated-8250df?logo=githubactions&logoColor=white)](https://github.com/Mindustry-Balancing/Balance-Patches/tree/automated) branch. It is automated by github actions, and automatically zips the patches directory to be downloaded by all players. The branch is locked to everybody except github actions, and commits to it will be reverted if it does not come from Github Actions.
