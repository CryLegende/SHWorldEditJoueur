package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Action;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;

import java.util.IdentityHashMap;
import java.util.Map;

/** Ce qu'une action fait de chaque sorte de bloc : ce qui vient à sa place, les objets que cela prend au joueur, et s'il lui rend les siens. Un seul fil. */
final class Fate {

    final Action action;
    /** Le bloc posé, null : rien. */
    final Kind placed;
    /** Le même bloc d'avant revient des centaines de fois. */
    private final Map<Kind, Kind> after = new IdentityHashMap<>();

    Fate(Action action, Kind placed) {
        this.action = action;
        this.placed = placed;
    }

    /** Le bloc posé, tourné comme celui qu'il remplace ; de l'air quand rien n'est posé. */
    Kind of(Kind before) {
        return after.computeIfAbsent(before, b -> ZoneManager.after(placed, b));
    }

    boolean takesDown(Kind before) {
        return ZoneManager.takesDown(action, before, of(before));
    }

    /** Il y avait un bloc, que le compte de l'île connaît. */
    boolean had(Kind before) {
        return action == Action.REMOVE || !before.replaceable;
    }

    int cost(Kind before) {
        return placed == null ? 0 : of(before).cost(before);
    }

    /** Objets pris pour changer les {@code count} premières cases. */
    int price(Positions cells, int count) {
        int price = 0;
        for (int i = 0; placed != null && i < count; i++) {
            price += cost(cells.kind[i]);
        }
        return price;
    }

    /** Tout ce qui a été demandé jusqu'ici, pour pouvoir le défaire. */
    Map<Kind, Kind> all() {
        return new IdentityHashMap<>(after);
    }
}
