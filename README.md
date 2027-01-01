<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHWorldEditJoueur

*Le BuildStick : un outil qui pose et enlève des blocs sur l'île du joueur, d'un clic ou par zones.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Le **BuildStick** change beaucoup de blocs d'un coup, en survie et sur l'île du joueur. Il dessine une zone du regard, un clic la remplit ou la vide. Les blocs viennent de l'inventaire du joueur ou y retournent, et chaque bloc changé use l'outil d'un point. Ce que le joueur n'a pas les blocs pour finir reste visible à sa place, le temps d'aller les chercher. Il sait aussi copier ce qui est bâti, le déplacer, et garder ses copies.

Utilisé sur : **Opale**.

## Le BuildStick

| Geste | Effet |
|---|---|
| Clic droit | Pose : met son bloc contre la face visée, comme à la main, jusqu'à 30 blocs de distance. Avec « remplacer » ou « enlever », choisi dans la fenêtre : met son bloc à la place du bloc visé, ou le reprend |
| Clic gauche | Enlève le bloc visé, quel que soit le geste choisi, même sans bloc choisi |
| Maintenir l'un ou l'autre | Dessine une zone, à remplir ou à vider, du bloc visé jusqu'où il regarde. Pour une grande zone, il avance sans relâcher, à pied ou en volant : elle le suit, jusqu'à 400 blocs de côté |
| Une zone attend | Le clic droit la finit, qu'elle pose, remplace ou enlève, où que le joueur regarde ; le clic gauche l'annule. S'il n'y a rien à y changer, elle s'en va avec ce clic. « Poser » n'y touche que les cases libres, « remplacer » que les blocs déjà là, qui reviennent au joueur. Ce qu'il ne peut pas finir devient un chantier |
| Maintenir sur la zone | L'étire : le côté qui s'allume est celui qui bouge. C'est celui qu'il vise, ou, au bord d'une zone plate et d'un côté qu'il ne voit pas, celui de ce bord. Par le dessus, une tour monte jusqu'au ciel s'il lève les yeux, un trou descend jusqu'au fond s'il les baisse. Un mur vu de face s'enfonce quand il lève les yeux, ou quand il en fait le tour ou le survole sans lâcher : c'est ainsi qu'une maison se prend entière, depuis sa façade |
| Clic molette | Le bloc visé, ou celui que montre un cadre, devient celui qu'il pose, même s'il n'en a pas. Rien ne bouge dans son inventaire |
| Touche F | Ouvre la fenêtre, et la referme : poser, remplacer ou enlever, choisir le bloc, recharger, voir ses chantiers, défaire la dernière fois (la souris y est déjà : F, puis un clic). Pendant qu'il dessine, elle dresse la zone en mur ou la remet à plat |
| Un bloc posé dessus à la souris | Dans l'inventaire, c'est celui qu'il pose. Aucun n'est pris, la pile retourne à sa place |

Les gestes sont ceux du mode créatif, et aucun ne demande de s'accroupir : un BuildStick sert presque toujours en vol, où s'accroupir fait descendre.

Un bouton relâché en moins de 0,2 s est un clic, même si le regard file déjà vers le bloc suivant ; tenu plus longtemps, il dessine. Ce temps se compte sur le jeu du joueur, donc une connexion lente n'y change rien. Devant un bloc qui répond au clic (trappe, tonneau, fourneau) et à plus de cinq blocs, le jeu ne dit pas quand le bouton est relâché : il faut l'y tenir 0,4 s pour dessiner.

**La première fois.** Ces gestes s'apprennent un par un, au viseur : choisir son bloc, dessiner une zone, la remplir, enlever un bloc, ouvrir la fenêtre. Chaque consigne attend que la précédente soit faite, et ne revient plus ensuite. Qui s'en servait déjà avant la version 4 ne lit que les deux dernières.

**Les chantiers.** Ce qu'un joueur ne finit pas tout de suite, une zone ou une copie, reste dessiné à sa place : ses blocs à venir en petit, et ce qui lui manque. Il le voit même sans l'outil en main, même après une déconnexion ou un redémarrage, et peut en avoir plusieurs à la fois, chacun avec son bloc (`sites` de `buildsticks.yml` : dix, gardés sept jours).

- Une zone devient un chantier s'il la clique sans avoir tous les blocs, s'il en dessine une autre avant de l'avoir remplie, s'il s'en éloigne ou s'il se déconnecte. S'il la redessine seulement mieux placée, avec le même bloc, la première s'efface.
- En le visant, le clic droit le continue avec ce qu'il a, quel que soit le bloc choisi ; le gauche l'efface. Ce qui est déjà bâti reste, et « défaire » remet le chantier. Avec « remplacer » et un autre bloc choisi, le même clic lui donne ce bloc.
- Maintenir le clic droit sur ses blocs à venir dessine une autre zone contre eux, comme contre de vrais blocs.
- La fenêtre dit ce qui manque en tout, et les continue tous de l'endroit où il est, du plus proche au plus loin, même à l'autre bout de son île. Un clic droit en montre la liste.
- Ce qui s'y bâtit à la main compte aussi : un chantier fini s'efface seul.

**Bâtir à plusieurs.** Les autres membres de l'île (coop compris) et le staff voient la zone pendant qu'il la dessine, et ses chantiers tant qu'il a l'outil en main, avec son pseudo et ce qu'il fait. Rien ne s'affiche pour qui a réduit ses effets visuels (`/shworldeditjoueur others off <joueur>`), et la zone d'un membre de l'équipe caché reste cachée comme lui.

**L'équipe.** Un membre du staff bâtit sur l'île d'un autre comme chez lui dès que son bypass est allumé (`/is admin bypass`, permission `superior.admin.bypass`). S'il est éteint, le refus le lui dit. Ses blocs viennent toujours de son inventaire.

**Copier et déplacer.** Deux gestes de plus dans la fenêtre, pour tous les joueurs. Avec `advanced.open: false`, seuls ceux qui ont la permission `shworldeditjoueur.advanced` les voient.

1. Le joueur dessine une zone sur la façade de ce qui est bâti, la maintient et en fait le tour : elle va jusqu'au fond. L'étiquette compte les blocs qui partent, et ceux qui restent là.
2. Un clic droit les met au bout de son BuildStick. Ils se dessinent en entier, un peu plus petits, là où il regarde. Clic gauche : un quart de tour. La fenêtre les retourne comme dans un miroir.
3. Un clic droit les pose, même en l'air : dans le vide, ils restent à la distance où ils étaient, et un bloc lointain aperçu par un trou ne les attire que si le joueur le vise un instant. **Copiés**, ils se paient avec les blocs de son inventaire, et ne vont que dans les cases libres. **Déplacés**, ils ne coûtent que l'usure de l'outil, et partent tous ou aucun : la place prise se montre en rouge.

**Au bloc près.** Clic droit maintenu, le modèle ne suit plus le regard et le joueur reste sur place : ses touches pour marcher, sauter et s'accroupir le poussent d'un bloc (gardées enfoncées, elles continuent), et F le tourne. Ces touches s'écrivent autour de lui, avec les noms qu'elles ont dans le jeu de chacun. Le bouton relâché, il reste calé là, même dans le vide : un clic droit le pose d'où que le joueur regarde, un clic gauche le reprend en main, et il se maintient encore pour l'ajuster. L'étiquette dit de combien il est décalé de l'original, ou de la copie d'avant. Posée alignée avec elle, une copie propose la suivante au même écart : dix étages, dix clics. Un côté de zone se règle pareil, en appuyant sur F pendant qu'on le tire. Le jeu n'envoie pas les flèches du clavier au serveur, mais il envoie ces touches-là.

**Ce qui manque à une copie.** Le clic pose tout ce que le joueur a, et l'étiquette dit d'avance sans quoi. Le reste ne demande rien : ni cadre, ni étiquette, ni place parmi ses dix chantiers, et ses clics passent au travers. Il redevient un chantier dès que le joueur a l'un de ces blocs sur lui, et s'oublie après `sites.forget-minutes` minutes, ou si l'on casse la copie.

« Enregistrer » garde ce qu'il tient dans « Mes modèles » (`advanced.saved`), à reprendre sur n'importe quelle île où il peut bâtir. Portes, escaliers et dalles gardent leur sens. Les cadres et les tableaux d'un mur se décrochent avant de le déplacer : le BuildStick le demande. Il lui faut notre fork de DivineMC : ailleurs, les deux gestes ne sont pas proposés.

**Les blocs qui gardent quelque chose.** Un BuildStick ne fait jamais disparaître ce qu'il y a dans un bloc. Il les reconnaît seul, sans liste à tenir, et dit au joueur ce qui reste là.

| Bloc | Enlever, remplacer | Copier | Déplacer |
|---|---|---|---|
| Four, pupitre, étagère, feu de camp… vide | oui, sauf un four qui a encore de l'expérience à rendre | oui, un neuf | oui, avec son réglage et son nom |
| Les mêmes avec des objets, un verrou ou un butin caché ; une ruche habitée | non | oui, un vide | non |
| Panneau écrit, bannière à motifs, tête, pot à tessons | non | non | oui, tel qu'il est |
| Générateur de SHGenerator | non | non | oui, avec son niveau, ses options et son coffre lié |
| Druse améliorée de SHDruses | oui, son objet garde ses améliorations | non | oui, avec ses améliorations |
| Coffre, baril, spawner, cœur grinçant, pile de WildStacker, ancre, coffre amélioré, lucky block, panneau de warp, bloc où un autre plugin a écrit | non | non | non |

Les coffres, les piles et les ancres sont dans les listes de `config.yml` (`banned-blocks`), chacune avec sa raison : `cut` pour ce qui ne s'enlève pas, `place` pour ce qui ne se pose ni ne se copie, `move` pour ce qui ne change pas de place.

**Où va une zone.** Son coin est toujours sous le viseur, et un bloc plein arrête la zone comme il arrête le regard : elle ne sort pas d'une pièce.

- Il regarde le sol : elle est à plat, même s'il le regarde plus loin qu'elle ne porte. S'il manque des blocs au niveau du bloc cliqué (le vide après un bord, un trou, l'intérieur d'un cadre), c'est là qu'ils vont, d'où qu'elle parte. Sinon, c'est une couche par-dessus.
- Il regarde plus haut : un mur se dresse, face à lui, sur la ligne qu'il vient de tracer au sol, ou jusqu'au mur dont il vise le haut ou le bout.
- Elle part du côté d'un bloc : tant qu'il regarde ce mur, elle le suit, pour ses rangs manquants ou une épaisseur devant lui. S'il regarde un autre bloc, elle va jusqu'à lui, à plat s'il est à la même hauteur, debout sinon : une poutre entre deux poteaux, une porte à boucher, un plafond vu de l'intérieur.
- Elle part du bout d'un mur : elle le prolonge, debout, sur la hauteur qu'il regarde.
- L'herbe, les fleurs et les torches n'arrêtent pas le regard. Viser le vide juste après un bord compte comme viser ce bord.
- Quand le bord de l'île ou la portée l'arrête, son étiquette le dit : « Avancez pour aller plus loin ».

**Le bloc posé.**

- Une zone dessinée garde le bloc qu'elle avait : en choisir un autre est pour la suite. Le choisir encore, juste après, l'y met aussi.
- Il se choisit au clic molette, en posant un bloc sur l'outil dans l'inventaire, ou dans la fenêtre, et reste écrit sur l'objet. Sans bloc choisi, un clic droit ouvre cette fenêtre.
- Il se pose dans l'état que le jeu lui donnerait à la main. Un escalier ou une bûche continue le sens de celui qu'on vise ; une rangée d'escaliers ou de fours se tourne en travers de sa longueur.
- Une dalle complète la même dalle et prolonge un sol de dalles à la même hauteur ; un mur de dalles se remplit de dalles entières.
- Un tapis ou une torche ne se posent que là où ils tiennent.
- Ce qui ne tenait qu'aux blocs enlevés, remplacés ou déplacés part avec eux : torches, rails, tapis, portes, échelles, plantes, cactus. Ces objets vont au joueur sans user l'outil, et « défaire » les remet. Défaire une pose rend aussi ce qui s'y est accroché depuis : une torche ne reste pas en l'air. Le sable, le gravier et les blocs interdits à l'outil (`banned-blocks.cut` : panneaux, canne à sucre, fil de redstone…) restent où ils sont.
- Ce qui ne rend rien une fois enlevé (verre, glace, selon `replace-give`) est annoncé sur la zone avant le clic, comme une récolte mûre, dont il ne rend que le plant.
- L'eau et la lave d'à côté coulent ou se retirent, comme après un coup de pioche ; un grand bassin se vide peu à peu. Celle qu'il enlève exprès ne revient pas des sources voisines.

**Le reste.**

- Ce qu'un clic ferait est montré d'avance : le bloc, ou la zone avec ses mesures, le nombre de blocs, ceux qui prennent la place d'un autre et ceux qui manquent.
- Une zone se dessine sans avoir les blocs, jusqu'à 300 000 cases (`zone.max-cells`). Un seul clic pose tout ce que le joueur a dans ses pages d'inventaire, couche par couche, et le reste devient un chantier. Une sélection à copier ou à déplacer, elle, l'attend `keep-minutes` minutes s'il change d'objet, de monde ou se déconnecte.
- Continué de loin, un chantier charge les morceaux de monde qu'il touche, quelques-uns à la fois, et les garde jusqu'à la fin de l'action.
- Clôtures, murets, vitres et angles d'escalier se relient.
- De près, un clic droit sur un bloc dont un plugin ouvre le menu (générateur, spawner, druse améliorée) ouvre ce menu, et rien d'autre. De plus loin que cinq blocs, il bâtit contre lui.
- Vide, un BuildStick reste au joueur, à recharger ou à réunir avec un autre (`break-when-empty`).
- L'île et son privilège, les blocs interdits, les objets rendus et le délai pour défaire se règlent dans `config.yml`. Les blocs viennent aussi des autres pages d'inventaire.
- Les couleurs de chaque geste, les sons et les icônes de la fenêtre se règlent dans `buildsticks.yml` (`colors`, `sounds`, `icons`), les textes dans `messages.yml`.
- Il se recharge contre des SHCoins depuis sa fenêtre (`refill` de `buildsticks.yml` : prix d'un bloc, moins cher pour certains grades, et quantités proposées). Sans Vault, ou à 0, le bouton n'est pas là.
- Deux BuildSticks se réunissent dans l'inventaire : l'un posé sur l'autre, ou tous d'un double clic. Leurs blocs s'additionnent.
- Il ne sert ni d'ingrédient, ni d'outil, ni d'objet à enchanter. De plus loin que d'habitude, il n'ouvre ni coffre ni porte.
- Joueur Bedrock, ou jeu d'avant la 1.21.2 : ces jeux ne disent pas quand le bouton est relâché. Une zone se commence alors par un clic droit, accroupi, et se finit par un autre ; un clic gauche entre les deux la dresse en mur. Leur clic gauche n'enlève qu'un bloc : pour une zone, ils choisissent « Enlever » dans la fenêtre, et accroupi + clic gauche ouvre cette fenêtre. Le réglage au bloc près leur manque aussi, leur jeu n'envoyant pas ces touches. Ils ne savent pas non plus que l'outil porte à trente blocs, et parlent d'un clic dans le vide : le plugin cherche alors lui-même ce que le joueur vise.

Il porte à trente blocs. Un clic plus lointain que la main est pris avant que le serveur ne le lise : aucun autre plugin ne le voit, donc un shop, un coffre ou une tête à trouver ne répondent pas de si loin. De près, une porte s'ouvre et une île se protège comme avec n'importe quel objet.

## Fonctionnement

- Rien ne fait attendre le joueur. Ce qu'il va changer est montré tout de suite et suit son regard ; un clic agit dans le tick où il arrive, même s'il change d'objet juste après.
- Rien de long ne se passe sur le fil principal. Une zone se lit, se vérifie et se prépare sur un autre fil, sur une copie du monde : les blocs, leurs raccords, les hauteurs, les paquets, les objets à prendre et à rendre, le compte de l'île. Le fil principal vérifie que rien n'a bougé depuis, prend les objets, échange les morceaux de monde et rend les autres. Une action lui coûte 0,05 à 0,3 ms, une seule fois, pour un bloc comme pour cinq mille. Si un bloc ou un objet a bougé entre-temps, rien n'est fait et tout se prépare de nouveau.
- Cet échange passe par `BlockBatch`, une API de [notre fork de DivineMC](https://github.com/CryLegende/DivineMC). Sur un Paper ordinaire, les blocs changent un par un, par tranches, dans le temps que leur donne `zone.work-ms`. C'est aussi ce qui arrive partout aux blocs qui peuvent garder quelque chose (fours, panneaux, têtes) et à ceux de `blocs-avec-donnees` quand on les enlève ou les remplace. Dans un déplacement, ils partent en un seul échange avec les autres.
- Ce que voit le porteur (bloc visé, zone, étiquette, textes) se calcule et s'envoie hors du fil principal. Un BuildStick en main lui coûte environ 0,01 ms par tick, et jusqu'à 0,1 ms tant que le joueur promène le coin d'une zone, même de cent mille cases : une zone aussi grande ne se lit que lorsqu'elle s'arrête de bouger.
- Les journaux (Prism, SHLogs), les évènements et l'enregistrement du compte de l'île suivent sur leurs propres fils.
- Aucun outil de construction n'est nécessaire. Les joueurs autour ne reçoivent que les blocs changés, environ deux octets chacun : ni chunk renvoyé, ni lumière refaite partout.
- Rien ne se perd ni ne se crée. Un essai (`ConservationTest`) joue des dizaines de milliers d'actions au hasard et vérifie qu'aucun bloc n'apparaît ni ne disparaît.
- S'il manque des blocs ou de la place, la zone s'arrête au bloc près et le reste devient un chantier. Dix chantiers ajoutent environ 0,01 ms par tick à leur joueur : ils ne se relisent que toutes les deux secondes, seulement là où il se trouve, et rien ne lui est envoyé tant que rien ne change.
- Un chantier est écrit dans `sites/`, un fichier par joueur : ses cases, son bloc et son geste, jamais un objet. Un fichier illisible est mis de côté sous un nom en `.illisible`, et la console le dit.
- Défaire rend la dernière action pendant `undo-time` secondes, une seule fois, en partant de la fin. Une zone remplie en plusieurs clics se défait en entier, tant que ses blocs tiennent dans l'inventaire ; le reste se défait la fois d'après. Ne reviennent que les blocs restés tels que le BuildStick les a laissés : un bloc cassé, poussé par un piston, doublé (dalle), entamé (gâteau) ou rempli reste où il est. L'eau et la lave reviennent. L'usure aussi. Perdu à la déconnexion et au redémarrage.
- Un modèle se pose, se déplace et se défait de la même façon, en un seul échange. Un bloc déplacé quitte sa place et arrive à l'autre dans le même tick : il n'existe jamais deux fois. Juste avant, ce qu'il garde est relu : un objet mis dans un four entre-temps le retient. Ce que le joueur voit au bout de son BuildStick tient en 500 morceaux au plus, les faces cachées ne sont pas envoyées, et un seul message le fait glisser d'une case à l'autre. En tenir un de 8 000 blocs coûte 0,02 à 0,05 ms par tick.
- Un modèle enregistré est un petit fichier de `models/`, un dossier par joueur : les blocs et leur sens, rien d'autre. Celui qu'une mise à jour du jeu rend illisible est mis de côté sous un nom en `.illisible`, et la console le dit.
- Seuls des blocs ordinaires se posent (pas d'objet nommé, enchanté, rempli ou propre à un plugin), d'une seule partie (ni porte, ni lit, ni grande fleur ; une copie, elle, reprend aussi les portes). Les feuilles posées ne tombent pas. Celui qui pose là où il se tient monte sur ses blocs (trois au plus, s'il a la place) ; un autre joueur n'est jamais emmuré, sa case reste vide.
- Ne s'enlèvent ni les blocs incassables en survie, ni ceux de `banned-blocks.cut`, ni ceux qui portent une métadonnée de `protected-metadata`, ni ceux dont l'objet rendu n'aurait pas tout ce qu'ils gardent (tableau plus haut).
- Ce qu'un plugin écrit dans un bloc le retient à sa place, même un plugin ajouté demain. `donnees-ignorees` nomme les seules données qui ne valent rien une fois le bloc parti.
- Objets rendus : `replace-give`, sinon l'objet du bloc. Une porte rend un objet pour ses deux moitiés, une dalle double deux dalles, des bougies ou des œufs de tortue leur nombre, un pot garni le pot et la plante.
- Le compte des blocs de l'île (SuperiorSkyblock2) suit chaque action dans le même tick et reste égal à un recalcul. Pendant un `/is level`, rien ne change : le joueur est prié d'attendre un instant, et sa zone aussi.
- Prism, s'il est là, note chaque bloc au nom du joueur sous ses actions `worldedit-place` et `worldedit-break`, et sait les défaire. Un bloc déplacé avec ce qu'il garde n'y est pas noté : Prism ne saurait rendre que son état, un retour en arrière le laisse entier à sa nouvelle place.

Ce que montre le BuildStick est envoyé par PacketEvents à ce joueur, et à ceux qui ont le droit de voir sa zone : rien n'existe sur le serveur.

| Où | Quoi |
|---|---|
| `buildstick/` | `StickSession` (ce que fait un joueur), `WorkZone` (la géométrie d'une zone, essayée à part dans un petit monde), `Surroundings` (le monde devant lui), `BlockShapes` et `Placement` (le sens des blocs), `StickSight`, `ZoneDisplay` et `Look` (ce qu'il voit et lit, dans quelles couleurs), `Onlookers` (ce qu'en voient les autres), `Lesson` (les premiers pas), `LeftButton` et `RightButton` (un bouton bref ou tenu : le jeu ne dit pas toujours quand il est relâché), `Steps`, `Freeze` et `KeysDisplay` (ses touches pendant un réglage, le joueur qui reste sur place, et leurs noms autour), `Follow` (à quelle distance se tient un modèle), `Momentum` (un clic de trop juste après la fin d'une zone), `Cue` (ce qu'il entend), `Target` (la zone ou le chantier qu'il vise), `Labels` (deux étiquettes qui se recouvrent), `Site` et `Sites` (les chantiers d'un joueur), `SiteView`, `SiteMenu` et `SiteStore` (ce qu'on en voit, leur liste, leur fichier), `FarChunks` (remplir de loin), `Cargo` et `Carried` (le modèle qu'il tient et où il se poserait), `ModelDisplay` (ce modèle à l'écran), `Models`, `ModelMenu` et `NameDialog` (ses modèles gardés), `StickItems` (l'objet), `StickManager` (les clics de près), `StickPackets` (les clics de loin) |
| `managers/` | `ZoneEditor` et `ZoneManager` (lire, changer, défaire), `SwapEdit` et `SwapUndo` (préparer à côté, échanger d'un coup), `Copier` (prendre une sélection, dire si elle tient là), `Paste` et `PasteUndo` (la poser, la défaire), `Falls` (ce qui ne tenait qu'aux blocs partis), `Fluids` (l'eau et la lave d'à côté), `Contents` (ce qu'un bloc garde), `Followers` (les blocs que d'autres plugins font suivre), `Model`, `Turn` et `ModelFile` (un modèle, ses quarts de tour, son fichier), `Blocks` (les règles, le compte de l'île), `Joints` (relier clôtures et murets), `Pockets` et `Stock` (les objets du joueur), `UndoLedger` et `Done` (ce qui peut se défaire), `Lift` (monter sur ses propres blocs) |
| `utils/` | `Kind` (ce qu'il faut savoir de chaque état de bloc, calculé une fois), `Reader` (lire une zone sans charger de chunk), `Batches` (le lien avec `BlockBatch`) |

## API

| Classe | Ce qu'elle dit |
|---|---|
| `BuildSticks` | Un service de Bukkit : reconnaître un BuildStick (`read`), et savoir ce que ferait celui qu'un joueur a en main (`work`). |
| `BlockKeeper` | Un service à inscrire par un plugin qui garde quelque chose à l'endroit d'un bloc : il dit quels blocs sont à lui dans une construction, et les fait suivre quand elle se déplace. Sans lui, un bloc marqué (`protected-metadata`) reste où il est. SHGenerator et SHDruses s'en servent. |
| `PlayerBuildStickEvent` | Ce qu'un joueur en fait : il dessine, il change des blocs, son clic est refusé, l'objet casse. Pour un plugin qui montre le geste, comme SH3DItems. |
| `PlayerCutBlocksEvent` | Des blocs viennent d'être retirés pour un joueur (enlevés, remplacés, ou posés puis défaits), juste avant de rendre les objets. Un plugin qui garde des données sur un bloc peut remplacer ce qu'il rend avec `setDrops(index, objets)`. |
| `PlayerPlaceBlocksEvent` | Des blocs viennent d'être posés, seulement si `annoncer-blocs-poses: true` (éteint par défaut). Pour un plugin qui distingue les blocs posés des blocs naturels (métiers, quêtes). |

Ces évènements ne s'annulent pas et, sans écouteur, ne sont pas construits. Les blocs ordinaires d'une zone s'annoncent juste après avoir changé, hors du fil principal (`isAsynchronous()`) : `setDrops` n'y a plus d'effet, et ce qui touche au monde doit repasser par une tâche. Ceux qui gardent quelque chose, et ceux de `blocs-avec-donnees`, s'annoncent sur le fil principal, avant que leurs objets soient rendus.

## Dépendances

- Obligatoires pour fonctionner : `SuperiorSkyblock2`, `PacketEvents`
- Optionnelles : `SHInventoryPages` (blocs des autres pages), `SHLogs` (journal), `Prism` (qui a changé quel bloc)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shworldeditjoueur reload` | `/shwe` | Recharge `config.yml`, `messages.yml` et `buildsticks.yml` (console comprise). Un fichier YAML invalide laisse l'ancienne configuration en place et affiche le fichier et la ligne de l'erreur. | `shworldeditjoueur.admin.reload` |
| `/shworldeditjoueur info [joueur]` | `/shwe` | Ce que coûte la recharge à un joueur, selon son grade. | `shworldeditjoueur.admin.info` |
| `/shworldeditjoueur sticks` | `/shwe` | Les BuildSticks de `buildsticks.yml`, et ce qu'ils coûtent au serveur. | `shworldeditjoueur.admin.sticks` |
| `/shworldeditjoueur give <joueur> <BuildStick> [quantité] [blocs]` | `/shwe` | Donne un BuildStick, neuf ou avec ce nombre de blocs, sans rien dire au joueur. | `shworldeditjoueur.admin.give` |
| `/shworldeditjoueur gift <joueur> <BuildStick> [quantité] [blocs]` | `/shwe` | L'offre : le joueur le lit dans le chat, et le reçoit à sa prochaine connexion s'il est absent (`gifts.yml`). | `shworldeditjoueur.admin.gift` |
| `/shworldeditjoueur others <on\|off> <joueur>` | `/shwe` | Lui montre ou non les zones des autres joueurs. Son choix est gardé. | `shworldeditjoueur.admin.others` |

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shworldeditjoueur.buildstick` | Permet de se servir d'un BuildStick. | `true` |
| `shworldeditjoueur.zones` | Voir les zones et les chantiers de tous les joueurs (staff). Les membres d'une île voient celles de leur île sans elle. | `op` |
| `shworldeditjoueur.advanced` | Copier, déplacer et garder des modèles tant que `advanced.open` vaut `false`. | `op` |
| `shworldeditjoueur.group.vip` | Recharge au prix VIP. | `op` |
| `shworldeditjoueur.group.vip+` | Recharge au prix VIP+. | `op` |
| `shworldeditjoueur.group.vipelite` | Recharge au prix VIP Elite. | `op` |
| `shworldeditjoueur.group.<groupe>` | Un nœud par groupe de `refill.group-prices` (`buildsticks.yml`) : un groupe `youtube` demande `shworldeditjoueur.group.youtube`, à accorder dans LuckPerms. De plusieurs groupes, un joueur paie le moins cher. | `op` |
| `shworldeditjoueur.admin` | Toutes les sous-commandes de `/shworldeditjoueur`. | `op` |
| `shworldeditjoueur.admin.reload` | `/shworldeditjoueur reload`. | `op` |
| `shworldeditjoueur.admin.info` | `/shworldeditjoueur info`. | `op` |
| `shworldeditjoueur.admin.sticks` | `/shworldeditjoueur sticks`. | `op` |
| `shworldeditjoueur.admin.give` | `/shworldeditjoueur give`. | `op` |
| `shworldeditjoueur.admin.gift` | `/shworldeditjoueur gift`. | `op` |
| `shworldeditjoueur.admin.others` | `/shworldeditjoueur others`. | `op` |

Le privilège d'île SuperiorSkyblock2 `SHWORLDEDIT_USE` (réglé par île dans `/is permissions`) n'est pas une permission de serveur : il reste inchangé.

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHWorldEditJoueur/
├── <a href="src/main/resources/buildsticks.yml">buildsticks.yml</a>
├── <a href="src/main/resources/config.yml">config.yml</a>
└── <a href="src/main/resources/messages.yml">messages.yml</a>
</pre>

Chaque action s'écrit dans le fichier `actions` du dossier `SHWorldEditJoueur` de SHLogs (`plugins/SHLogs/`). Sans SHLogs, les lignes passent dans la console.

## Compilation

Java 25 et Maven, avec SHLogs et SHInventoryPages installés dans le dépôt Maven local (`mvn install` dans chacun), les jars `prism-api` et `prism-paper-api` de Prism 4.5 (`mvn install:install-file`, groupe `org.prism_mc`), et le paquet `org.bxteam.divinemc.block` de notre fork de DivineMC (groupe `org.bxteam.divinemc`, artefact `block-batch`, version 1) :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
