package org.Cry_Legende.sHWorldEditJoueur.hooks;

import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.prism_mc.prism.api.actions.Action;
import org.prism_mc.prism.api.actions.types.ActionType;
import org.prism_mc.prism.api.activities.Cause;
import org.prism_mc.prism.api.services.recording.RecordingService;
import org.prism_mc.prism.paper.api.PrismPaperApi;
import org.prism_mc.prism.paper.api.activities.PaperActivity;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Prism (facultatif) note chaque bloc changé au nom du joueur, sous les mêmes actions qu'une édition WorldEdit : la baguette les montre, un retour en
 * arrière les défait. Hors du fil principal : sa file reçoit des blocs de n'importe quel fil.
 */
public final class PrismHook {

    /** Des blocs changés ensemble : quand, et pour chacun sa place, ce qu'il y avait, ce qu'il y a. */
    public interface Changes {
        int size();

        /** L'heure du changement : il ne s'écrit parfois que plus tard. */
        long at();

        int x(int i);

        int y(int i);

        int z(int i);

        Kind before(int i);

        Kind after(int i);
    }

    public static boolean present() {
        return Bukkit.getPluginManager().isPluginEnabled("prism");
    }

    /** À n'appeler que si {@link #present}. Tout fil. */
    public static void record(Player player, World world, Changes changes) {
        Link.record(player, world, changes);
    }

    /** Sa file est à moitié pleine : la base ne suit plus, et une file pleine jette aussi ce que les autres plugins y mettent. À n'appeler que si {@link #present}. */
    public static boolean late() {
        return Link.late();
    }

    private PrismHook() {
    }

    /** Seul endroit qui nomme les classes de Prism : chargé au premier appel, donc jamais sans lui. */
    private static final class Link {

        /** Le même changement revient des centaines de fois. */
        private record Pair(Kind before, Kind after) {
        }

        private static final Map<Kind, BlockState> VIEWS = new ConcurrentHashMap<>();

        static boolean late() {
            PrismPaperApi prism = Bukkit.getServicesManager().load(PrismPaperApi.class);
            return prism != null && prism.recordingService().queue().remainingCapacity() < prism.recordingService().queue().size();
        }

        static void record(Player player, World world, Changes changes) {
            PrismPaperApi prism = Bukkit.getServicesManager().load(PrismPaperApi.class);
            if (prism == null) {
                return;
            }
            ActionType place = prism.actionTypeRegistry().actionType("worldedit-place").orElse(null), broke = prism.actionTypeRegistry().actionType("worldedit-break").orElse(null);
            RecordingService log = prism.recordingService();
            Cause cause = PaperActivity.toCause(player);
            Map<Pair, Action> actions = new HashMap<>();
            for (int i = 0; i < changes.size(); i++) {
                Kind before = changes.before(i), after = changes.after(i);
                boolean removed = after.material.isAir();
                if (removed ? broke == null || before.material.isAir() : place == null) {
                    continue;
                }
                Action action = actions.computeIfAbsent(new Pair(before, after), p -> removed ? prism.actionFactory().createBlockAction(broke, view(before))
                    : prism.actionFactory().createBlockAction(place, view(after), before.material.isAir() ? null : view(before)));
                log.addToQueue(PaperActivity.builder().action(action).timestamp(changes.at()).location(new Location(world, changes.x(i), changes.y(i), changes.z(i))).cause(cause).build());
            }
        }

        /** Prism ne lit d'un bloc que son type et son état. Il ne cherche pas de contenu : un bloc qui en a ne lui est pas confié. */
        private static BlockState view(Kind kind) {
            return VIEWS.computeIfAbsent(kind, k -> (BlockState) Proxy.newProxyInstance(BlockState.class.getClassLoader(), new Class<?>[] {BlockState.class}, (self, method, args) -> switch (method.getName()) {
                case "getBlockData" -> k.data.clone();
                case "getType" -> k.material;
                case "hashCode" -> System.identityHashCode(self);
                case "equals" -> self == args[0];
                case "toString" -> k.toString();
                default -> throw new UnsupportedOperationException(method.getName());
            }));
        }
    }
}
