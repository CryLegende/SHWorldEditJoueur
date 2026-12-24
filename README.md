<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHWorldEditJoueur

*Permet aux joueurs de placer ou couper des blocs en survie avec un coût et des limites.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Permet aux joueurs de placer ou couper des blocs en survie avec un coût et des limites.

Utilisé sur : **Opale**.

## Fonctionnement

- La sélection est lue hors du thread principal, au comptage de la commande comme à la confirmation : une grande sélection ne fait pas ramer le serveur.
- La modification se fait ensuite en un seul tick : chaque bloc est relu, l'argent et les objets sont pris, les blocs sont posés ou retirés, puis relus. Le joueur paie et reçoit exactement ce qui a changé. Un bloc cassé ou posé entre la lecture et la confirmation est laissé de côté.
- Un seul `/place` ou `/cut` à la fois par joueur et par île.
- `/place` ouvre une fenêtre (`place-menu`) : la forme de la pose en haut (plein, murs, sol, contour), l'inventaire du joueur dessous, où il clique le bloc à poser. Chaque forme montre ses emplacements libres et son prix. Fermer la fenêtre garde la pose en attente : le bloc peut encore se cliquer dans l'inventaire seul, avec la forme choisie. Le sélecteur de SHInventoryPages marche depuis la fenêtre.
- Les blocs posés viennent de l'inventaire porté, puis de toutes les autres pages d'inventaire (SHInventoryPages), pages réservées comprises : le joueur a choisi ce bloc. La main secondaire n'est jamais touchée.
- `/place` ne pose que des blocs ordinaires (pas d'objet nommé, enchanté, rempli ou propre à un plugin) et refuse les blocs en deux parties (porte, lit, grande fleur). Les feuilles sont posées comme par un joueur : elles ne tombent pas.
- Une pose arrêtée avant la fin (plus de blocs, limite du groupe) dit combien il en reste, avec un bouton `[Continuer]` qui reprend la même forme et le même bloc avec ce que le joueur a maintenant. Seule la dernière pose incomplète se reprend ; elle est oubliée à la déconnexion.
- `[Défaire]` rend le dernier `/place` pendant `undo-time` secondes (5 minutes), une seule fois. Ne sont rendus que les blocs encore à leur place et tels que posés par cette pose : un bloc cassé (même si le même bloc est reposé au même endroit), poussé par un piston, tombé, repris par `/cut` ou un remplacement, doublé (dalle), entamé (gâteau), rempli ou qui a servi (four) reste où il est, et le message dit combien. L'argent rendu suit : le prix payé pour chaque bloc rendu. L'eau et la lave remplies reviennent. Les droits sur l'île sont relus au clic. Rien n'est gardé sur disque : perdu à la déconnexion et au redémarrage.
- « Remplacer un bloc » (dans la fenêtre) liste les blocs de la zone que `/cut` saurait prendre, avec leur nombre et le prix pour tous. Le bloc choisi est enlevé comme par `/cut` (mêmes interdits, mêmes objets rendus) et le nouveau posé comme par `/place`, aux deux prix, en une seule fois. S'il manque des blocs, de l'argent ou de la place, le remplacement s'arrête au bloc près et propose `[Continuer]`. Il ne se défait pas.
- Ce qui se trouve dans la zone d'une pose (objet au sol, cadre, animal) n'est pas supprimé, même quand FAWE est réglé pour le faire (`keep-entities-in-blocks: false`).
- `/cut` annonce le prix total avec les boutons `[Couper]` et `[Annuler]` ; `/cut confirm` et `/cut cancel` restent valables.
- Une action se confirme depuis le monde de la sélection : depuis un parcours ou un duel, elle toucherait un inventaire prêté.
- `/cut` ne coupe jamais l'air, les blocs incassables en survie, les blocs de `banned-blocks.cut` ni ceux qui portent une métadonnée de `protected-metadata`. Dans `banned-blocks`, une famille de blocs du jeu s'écrit avec un `#` (`"#minecraft:all_signs"`) et prend d'elle-même les blocs des prochaines versions. Il laisse en place les blocs qui gardent quelque chose : conteneur non vide, pupitre avec livre, juke-box avec disque, ruche habitée, bannière à motifs, feu de camp garni, spawner.
- Objets rendus par `/cut` : `replace-give`, sinon l'objet du bloc. Une porte ou une grande fleur rend un objet pour ses deux moitiés, une dalle double deux dalles, des bougies, cornichons de mer, œufs de tortue, pétales ou couches de neige leur nombre, un pot garni le pot et la plante.
- Le compte des blocs de l'île (SuperiorSkyblock2) suit son propre calcul : les deux moitiés d'une porte comptent, une dalle double compte pour deux.
- Le compte est tenu à jour à chaque pose, coupe, remplacement et `[Défaire]` : il reste égal à un recalcul.
- Chaque `/place` et `/cut` est une édition WorldEdit au nom du joueur : les journaux qui écoutent WorldEdit (Prism, SHGuard) la rangent à son nom, et un retour en arrière Prism sur ce joueur la défait. Rien d'autre ne change : ni limite ni zone FAWE du joueur, et l'historique FAWE reste celui de la console (un `//undo` ne rend jamais les blocs d'un `/cut`).

## API

`org.Cry_Legende.sHWorldEditJoueur.api.PlayerCutBlocksEvent` : appelé sur le thread principal quand le plugin vient de retirer des blocs pour un joueur (`/cut`, blocs enlevés par un remplacement, `[Défaire]`), juste avant de rendre les objets. Il donne le joueur, le monde et chaque bloc coupé (position, matériau). Un plugin qui garde des données sur un bloc ailleurs que dans le bloc (par exemple dans le chunk) peut remplacer les objets rendus pour ce bloc avec `setDrops(index, objets)`. Les blocs sont déjà retirés et payés : l'événement ne s'annule pas. Sans écouteur, il n'est pas construit.

`org.Cry_Legende.sHWorldEditJoueur.api.PlayerPlaceBlocksEvent` : son pendant pour les blocs posés par `/place` et par un remplacement, seulement si `settings.annoncer-blocs-poses: true` (éteint par défaut). Appelé une fois par action, sur le thread principal, dans le tick de la pose. Il donne le joueur, le monde et chaque bloc vraiment en place (position, matériau), au plus `max-blocks` du groupe. Un plugin qui distingue les blocs posés des blocs naturels (métiers, quêtes) les note ici et les oublie avec `PlayerCutBlocksEvent`, `[Défaire]` compris. Il ne s'annule pas et, sans écouteur, n'est pas construit.

## Dépendances

- Obligatoires pour fonctionner : `SuperiorSkyblock2`, `FastAsyncWorldEdit`, `Vault` (et un plugin d'économie)
- Optionnelles : `SHInventoryPages` (blocs des autres pages), `SHLogs` (journal)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/place [cancel]` | `/p` | Place des blocs dans votre sélection, ou en remplace. | `shworldeditjoueur.use` |
| `/place continuer` | `/p` | Reprend la dernière pose incomplète (bouton `[Continuer]`). | `shworldeditjoueur.use` |
| `/place defaire` | `/p` | Rend le dernier `/place` (bouton `[Défaire]`). | `shworldeditjoueur.use` |
| `/cut [confirm\|cancel]` | — | Coupe les blocs de votre sélection. | `shworldeditjoueur.use` |
| `/shworldeditjoueur reload` | `/shwe` | Recharge `config.yml` et `messages.yml` (console comprise). Un fichier YAML invalide laisse l'ancienne configuration en place et affiche le fichier et la ligne de l'erreur. Les actions en attente ne changent pas. | `shworldeditjoueur.admin.reload` |
| `/shworldeditjoueur info [joueur]` | `/shwe` | Palier appliqué à un joueur : groupe, limite de blocs, prix, action en attente. | `shworldeditjoueur.admin.info` |

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shworldeditjoueur.use` | Permet d'utiliser `/place` et `/cut`. | `true` |
| `shworldeditjoueur.group.default` | Palier par défaut. | `true` |
| `shworldeditjoueur.group.vip` | Palier VIP. | `op` |
| `shworldeditjoueur.group.vip+` | Palier VIP+. | `op` |
| `shworldeditjoueur.group.vipelite` | Palier VIP Elite. | `op` |
| `shworldeditjoueur.group.<groupe>` | Un nœud par groupe de la section `groups` de `config.yml` (exemple : un groupe `youtube` demande `shworldeditjoueur.group.youtube`, à accorder dans LuckPerms). Le groupe de plus haute priorité dont le joueur a le nœud s'applique. | `op` (non déclaré) |
| `shworldeditjoueur.admin` | Toutes les sous-commandes de `/shworldeditjoueur`. | `op` |
| `shworldeditjoueur.admin.reload` | `/shworldeditjoueur reload`. | `op` |
| `shworldeditjoueur.admin.info` | `/shworldeditjoueur info`. | `op` |

Le privilège d'île SuperiorSkyblock2 `SHWORLDEDIT_USE` (réglé par île dans `/is permissions`) n'est pas une permission de serveur : il reste inchangé.

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHWorldEditJoueur/
├── <a href="src/main/resources/config.yml">config.yml</a>
└── <a href="src/main/resources/messages.yml">messages.yml</a>
</pre>

Les poses, coupes, remplacements et poses défaites sont écrits dans le fichier `actions` du dossier `SHWorldEditJoueur` de SHLogs (`plugins/SHLogs/`). Sans SHLogs, les lignes passent dans la console.

## Compilation

Java 25 et Maven, avec SHLogs et SHInventoryPages installés dans le dépôt Maven local (`mvn install` dans chacun) :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
