<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHWorldEditJoueur

*Permet aux joueurs de placer ou couper des blocs en survie, contre de l'argent ou avec un BuildStick.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Permet aux joueurs de changer beaucoup de blocs d'un coup sur leur île, en survie et avec des limites. De deux façons :

- `/place` et `/cut`, sur une sélection WorldEdit, contre de l'argent.
- Le **BuildStick**, un outil : le joueur dessine la zone du regard, et chaque bloc changé l'use d'un point. Voir [Le BuildStick](#le-buildstick).

Utilisé sur : **Opale**.

## Le BuildStick

| Geste | Effet |
|---|---|
| Clic droit | Met son bloc à la place du bloc visé, jusqu'à 30 blocs de distance. Contre la face visée s'il est accroupi, ou si le bloc visé est déjà le bon |
| Clic droit maintenu | Dessine une zone, du bloc visé jusqu'où il regarde. En levant les yeux, un mur se dresse ; accroupi, la zone est contre la face |
| Clic droit sur la zone | La remplit, dans le vide comme à la place des autres blocs, qui reviennent au joueur |
| Maintenu sur la zone | Tire la face qu'il regarde : hauteur, longueur, épaisseur |
| Clic gauche | Passe de « poser » à « enlever » ; sur la zone, l'efface |
| Accroupi + clic gauche | La fenêtre : poser ou enlever, choisir le bloc, défaire la dernière fois |
| Clic molette | C'est le bloc visé qu'il posera |

- Sans bloc choisi, il pose le même que celui qu'il vise. Le bloc choisi reste écrit sur l'objet.
- Ce qu'un clic ferait est montré d'avance : le bloc, ou la zone avec ses mesures, le nombre de blocs, ceux qui prennent la place d'un autre et ceux qui manquent.
- Une zone se dessine sans avoir les blocs. Le clic pose ce que le joueur a, et la zone attend la suite. Elle attend aussi s'il change d'objet ou de monde, s'éloigne ou se déconnecte (`keep-minutes`) : il la revoit dès qu'il revient près d'elle avec un BuildStick en main.
- Marches, dalles et bûches se posent dans le bon sens ; clôtures, murets, vitres et angles d'escalier se relient.
- Mêmes règles que `/place` et `/cut` : île et privilège, `max-blocks` du groupe par clic, blocs interdits, objets rendus, autres pages d'inventaire, `undo-time`.
- Deux BuildSticks se réunissent dans l'inventaire : l'un posé sur l'autre, ou tous d'un double clic. Leurs blocs s'additionnent.
- Il ne sert ni d'ingrédient, ni d'outil, ni d'objet à enchanter. De plus loin que d'habitude, il n'ouvre ni coffre ni porte.
- Avec SH3DItems, on le voit en 3D dans la main (`Look3D`) : un Enderman qui porte le bloc à poser. Sans lui, il garde l'image de son outil et tout marche pareil.
- Joueur Bedrock, ou jeu d'avant la 1.21.2 : ces jeux ne disent pas quand le bouton est relâché. Une zone se commence et se finit alors par un clic, accroupi.

Ce que montre le BuildStick est envoyé à ce seul joueur, par PacketEvents : rien n'existe sur le serveur. Le code est dans `buildstick/` : `StickSession` (ce que fait un joueur), `WorkZone` (la géométrie, essayée à part), `StickItems` (l'objet), `StickManager` (les clics de près), `StickPackets` (les clics de loin).

Il porte à trente blocs. Un clic plus lointain que la main est pris avant que le serveur ne le lise : aucun autre plugin ne le voit, donc un shop, un coffre ou une tête à trouver ne répondent pas de si loin. De près, une porte s'ouvre et une île se protège comme avec n'importe quel objet.

## Fonctionnement

- La sélection est lue hors du thread principal, au comptage de la commande comme à la confirmation : une grande sélection ne fait pas ramer le serveur.
- La modification se fait ensuite en un seul tick : chaque bloc est relu, l'argent et les objets sont pris, les blocs sont posés ou retirés, puis relus. Le joueur paie et reçoit exactement ce qui a changé. Un bloc cassé ou posé entre la lecture et la confirmation est laissé de côté.
- Un seul `/place` ou `/cut` à la fois par joueur et par île.
- `/place` ouvre une fenêtre (`place-menu`) : la forme de la pose en haut (plein, murs, sol, contour), l'inventaire du joueur dessous, où il clique le bloc à poser. Chaque forme montre ses emplacements libres et son prix. Fermer la fenêtre garde la pose en attente : le bloc peut encore se cliquer dans l'inventaire seul, avec la forme choisie. Le sélecteur de SHInventoryPages marche depuis la fenêtre.
- Tant que la fenêtre est ouverte, les objets que `/place` refuserait sont voilés de blanc dans l'inventaire du joueur (outils, portes, blocs interdits ou nommés, et le bloc à remplacer lui-même). Seul ce joueur le voit, aucun objet n'est modifié (`VoileObjets` du socle). La fenêtre d'un BuildStick fait pareil.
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

### Changer une zone sans prix

`org.Cry_Legende.sHWorldEditJoueur.api.ZoneEditor`, dans le ServicesManager de Bukkit tant que le plugin est en marche : poser, remplacer ou enlever des blocs au nom d'un joueur, sans argent. C'est ce dont se sert le BuildStick. Rien n'est écrit au joueur : l'appelant parle, avec les textes de refus de `messages.yml` s'il le veut.

```java
ZoneEditor editor = Bukkit.getServicesManager().load(ZoneEditor.class);
if (editor.refusal(player, world) == null) {
    long[] cells = editor.cells(player, Action.PLACE, world, x0, y0, z0, x1, y1, z1, null, 16384);
    Result result = editor.apply(player, Action.PLACE, world, cells, block, null);   // result.changed() blocs posés
}
editor.undo(player);
```

| Appel | Ce qu'il fait |
|---|---|
| `refusal`, `area`, `limit`, `placeable`, `removable`, `itemsPerBlock`, `owned` | Les règles : île et privilège, bords de l'île, limite du groupe, blocs autorisés, objets qu'il faut et objets du joueur. |
| `cells` | Les cases d'une zone que l'action changerait, dans l'île seulement, sans charger de chunk. |
| `apply` | Pose (`PLACE`), remplace (`REPLACE`), enlève (`REMOVE`) ou met un bloc partout, dans le vide comme à la place des autres (`SET`), tout de suite, en un tick, au plus la limite du groupe, et dit pourquoi elle s'est arrêtée. |
| `canUndo`, `undo` | Défait la dernière action du joueur faite par `apply`, une fois, dans le délai de `undo-time`. Le `[Défaire]` de `/place` reste à part. |

- Mêmes règles que `/place` et `/cut` : île et privilège, `max-blocks` du groupe, `banned-blocks`, `protected-metadata`, blocs qui gardent quelque chose, `replace-give`, autres pages d'inventaire, compte de l'île, annonces aux autres plugins, journal staff (« au BuildStick »). La permission `shworldeditjoueur.use` ne concerne que les commandes.
- Tout est relu dans `apply` : des cases données deux fois, périmées, hors de l'île ou d'un chunk absent ne coûtent et ne rendent rien. `REMOVE` et `REPLACE` s'arrêtent quand les objets rendus ne tiendraient plus chez le joueur, `/cut` les pose à ses pieds.
- Un bloc posé garde de l'état demandé ce qu'un joueur choisit (sens, moitié, raccords, nombre) et coûte ce que `/cut` rendrait pour lui : deux dalles pour une dalle double, quatre bougies pour quatre. Le reste est celui d'un bloc neuf, sans eau : une verrue du Nether mûre ou une ruche pleine se posent jeunes et vides. Des feuilles posées ne tombent pas.
- `REPLACE` garde le sens de chaque bloc remplacé : un toit d'escaliers garde ses pentes, des bûches leur axe, des dalles leur moitié.
- `undo` après `REMOVE` repose les blocs comme ils étaient, en reprenant les objets rendus, autant que le joueur en a encore. Un bloc dont un autre plugin avait remplacé les objets (`PlayerCutBlocksEvent.setDrops`) ne se repose pas. Une case changée entre-temps est laissée.
- Les blocs changent un par un, pas par chunks entiers comme avec FAWE : les joueurs proches ne reçoivent que ces blocs. Prism les note comme une édition WorldEdit au nom du joueur ; l'historique de FAWE ne les garde pas.
- `cells`, `apply` et `undo` s'appellent depuis une tâche du planificateur, sur le thread principal. Ailleurs, elles lèvent une exception sans rien toucher.

Mesuré dans un tick : `cells` 2 ms pour 128 × 128 cases et 0,7 ms pour 25 × 25 × 10 ; `apply` 0,1 ms pour 9 blocs et 11 ms pour 5 000.

### Événements

`org.Cry_Legende.sHWorldEditJoueur.api.PlayerCutBlocksEvent` : appelé sur le thread principal quand le plugin vient de retirer des blocs pour un joueur (`/cut`, blocs enlevés par un remplacement, `[Défaire]`, et de même par `ZoneEditor`), juste avant de rendre les objets. Il donne le joueur, le monde et chaque bloc coupé (position, matériau). Un plugin qui garde des données sur un bloc ailleurs que dans le bloc (par exemple dans le chunk) peut remplacer les objets rendus pour ce bloc avec `setDrops(index, objets)`. Les blocs sont déjà retirés et payés : l'événement ne s'annule pas. Sans écouteur, il n'est pas construit.

`org.Cry_Legende.sHWorldEditJoueur.api.PlayerPlaceBlocksEvent` : son pendant pour les blocs posés par `/place`, par un remplacement ou par `ZoneEditor` (blocs remis par son `undo` compris), seulement si `settings.annoncer-blocs-poses: true` (éteint par défaut). Appelé une fois par action, sur le thread principal, dans le tick de la pose. Il donne le joueur, le monde et chaque bloc vraiment en place (position, matériau), au plus `max-blocks` du groupe. Un plugin qui distingue les blocs posés des blocs naturels (métiers, quêtes) les note ici et les oublie avec `PlayerCutBlocksEvent`, `[Défaire]` compris. Il ne s'annule pas et, sans écouteur, n'est pas construit.

## Dépendances

- Obligatoires pour fonctionner : `SuperiorSkyblock2`, `FastAsyncWorldEdit`, `Vault` (et un plugin d'économie)
- Optionnelles : `PacketEvents` (les BuildSticks ne marchent pas sans lui), `SH3DItems` (les voir en 3D), `SHInventoryPages` (blocs des autres pages), `SHLogs` (journal)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/place [cancel]` | `/p` | Place des blocs dans votre sélection, ou en remplace. | `shworldeditjoueur.use` |
| `/place continuer` | `/p` | Reprend la dernière pose incomplète (bouton `[Continuer]`). | `shworldeditjoueur.use` |
| `/place defaire` | `/p` | Rend le dernier `/place` (bouton `[Défaire]`). | `shworldeditjoueur.use` |
| `/cut [confirm\|cancel]` | — | Coupe les blocs de votre sélection. | `shworldeditjoueur.use` |
| `/shworldeditjoueur reload` | `/shwe` | Recharge `config.yml`, `messages.yml` et `buildsticks.yml` (console comprise). Un fichier YAML invalide laisse l'ancienne configuration en place et affiche le fichier et la ligne de l'erreur. Les actions en attente ne changent pas. | `shworldeditjoueur.admin.reload` |
| `/shworldeditjoueur info [joueur]` | `/shwe` | Palier appliqué à un joueur : groupe, limite de blocs, prix, action en attente. | `shworldeditjoueur.admin.info` |
| `/shworldeditjoueur sticks` | `/shwe` | Les BuildSticks de `buildsticks.yml`, et ce qu'ils coûtent au serveur. | `shworldeditjoueur.admin.sticks` |
| `/shworldeditjoueur give <joueur> <BuildStick> [quantité] [blocs]` | `/shwe` | Donne un BuildStick, neuf ou avec ce nombre de blocs. | `shworldeditjoueur.admin.give` |

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shworldeditjoueur.use` | Permet d'utiliser `/place` et `/cut`. | `true` |
| `shworldeditjoueur.buildstick` | Permet de se servir d'un BuildStick. | `true` |
| `shworldeditjoueur.group.default` | Palier par défaut. | `true` |
| `shworldeditjoueur.group.vip` | Palier VIP. | `op` |
| `shworldeditjoueur.group.vip+` | Palier VIP+. | `op` |
| `shworldeditjoueur.group.vipelite` | Palier VIP Elite. | `op` |
| `shworldeditjoueur.group.<groupe>` | Un nœud par groupe de la section `groups` de `config.yml` (exemple : un groupe `youtube` demande `shworldeditjoueur.group.youtube`, à accorder dans LuckPerms). Le groupe de plus haute priorité dont le joueur a le nœud s'applique. | `op` (non déclaré) |
| `shworldeditjoueur.admin` | Toutes les sous-commandes de `/shworldeditjoueur`. | `op` |
| `shworldeditjoueur.admin.reload` | `/shworldeditjoueur reload`. | `op` |
| `shworldeditjoueur.admin.info` | `/shworldeditjoueur info`. | `op` |
| `shworldeditjoueur.admin.sticks` | `/shworldeditjoueur sticks`. | `op` |
| `shworldeditjoueur.admin.give` | `/shworldeditjoueur give`. | `op` |

Le privilège d'île SuperiorSkyblock2 `SHWORLDEDIT_USE` (réglé par île dans `/is permissions`) n'est pas une permission de serveur : il reste inchangé.

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHWorldEditJoueur/
├── <a href="src/main/resources/buildsticks.yml">buildsticks.yml</a>
├── <a href="src/main/resources/config.yml">config.yml</a>
└── <a href="src/main/resources/messages.yml">messages.yml</a>
</pre>

Les poses, coupes, remplacements et poses défaites sont écrits dans le fichier `actions` du dossier `SHWorldEditJoueur` de SHLogs (`plugins/SHLogs/`), ceux du BuildStick avec « au BuildStick » et sans prix. Sans SHLogs, les lignes passent dans la console.

## Compilation

Java 25 et Maven, avec SHLogs, SHInventoryPages et SH3DItems installés dans le dépôt Maven local (`mvn install` dans chacun) :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
