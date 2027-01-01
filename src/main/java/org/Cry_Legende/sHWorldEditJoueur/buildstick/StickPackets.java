package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientHeldItemChange;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPickItemFromBlock;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPickItemFromEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerBlockPlacement;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerInput;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientUseItem;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAcknowledgeBlockChanges;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.util.Vector;

import java.util.UUID;
import java.util.logging.Level;

/**
 * Les clics d'un BuildStick, pris avant que le serveur ne les lise. Il porte à trente blocs : annoncé à tous les plugins, un clic si lointain
 * ouvrirait un shop, trouverait une tête cachée ou remplirait un coffre. Au-delà de la main, le serveur n'en sait donc rien. De près, le clic sur un
 * bloc suit le chemin de toujours : une porte s'ouvre, une île se protège ({@link StickManager#onRight}).
 *
 * <p>Les deux boutons tenus et relâchés se lisent ici aussi, comme le clic molette et la touche F : le serveur mettrait le bloc visé à la place du BuildStick, ou le passerait
 * dans l'autre main, et un autre plugin répond à cette touche même quand personne ne la lui laisse. Un clic gauche n'arrive jamais au serveur, même de près : personne n'y creuse
 * ({@link LeftButton}). Ses touches de déplacement ne font que s'y lire ({@link Steps}). Tout tourne sur le fil réseau du joueur : rien n'y touche au monde, tout est demandé à sa {@link StickSession}.
 */
final class StickPackets extends PacketListenerAbstract {

    /** Son jeu dit « je me sers de mon objet » juste après son clic sur un bloc ou une créature, dans le même envoi (ns). */
    private static final long SAME_CLICK = 25_000_000L;
    /** Le bras d'un joueur Bedrock bouge un ou deux ticks après son clic droit : ce n'est pas un clic gauche. */
    private static final long ITS_ARM = 150_000_000L;

    private final StickManager manager;

    StickPackets(StickManager manager) {
        // après ceux qui ne font que lire, comme SH3DItems : son modèle répond au clic à l'instant même
        super(PacketListenerPriority.HIGHEST);
        this.manager = manager;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.isCancelled() || !(event.getPacketType() instanceof PacketType.Play.Client type)) {
            return;
        }
        boolean moves = false;
        switch (type) {
            case CLIENT_TICK_END, PLAYER_BLOCK_PLACEMENT, USE_ITEM, PLAYER_DIGGING, INTERACT_ENTITY, ATTACK, PUNCH, ANIMATION, HELD_ITEM_CHANGE, PICK_ITEM_FROM_BLOCK, PICK_ITEM_FROM_ENTITY, PLAYER_INPUT -> {
            }
            case PLAYER_ROTATION, PLAYER_POSITION, PLAYER_POSITION_AND_ROTATION -> moves = true;
            default -> {
                return;
            }
        }
        UUID id = event.getUser().getUUID();
        StickSession session = id == null ? null : manager.session(id);
        if (session == null) {
            return;
        }
        PacketWrapper<?> read = event.getLastUsedWrapper();
        try {
            if (type == PacketType.Play.Client.CLIENT_TICK_END) {
                session.clock++;
                if (session.holds()) {
                    session.ticked();
                }
                return;
            }
            if (moves) {
                if (session.watches()) {
                    WrapperPlayClientPlayerFlying m = new WrapperPlayClientPlayerFlying(event);
                    var l = m.getLocation();
                    session.moved(m.hasPositionChanged() ? l.getX() : Double.NaN, l.getY(), l.getZ(), m.hasRotationChanged() ? l.getYaw() : Float.NaN, l.getPitch());
                }
            } else if (type == PacketType.Play.Client.HELD_ITEM_CHANGE) {
                session.hand(new WrapperPlayClientHeldItemChange(event).getSlot());
            } else if (type == PacketType.Play.Client.PLAYER_INPUT) {
                WrapperPlayClientPlayerInput in = new WrapperPlayClientPlayerInput(event);
                session.keys(bit(in.isForward(), Steps.FORWARD) | bit(in.isBackward(), Steps.BACK) | bit(in.isLeft(), Steps.LEFT) | bit(in.isRight(), Steps.RIGHT)
                    | bit(in.isJump(), Steps.UP) | bit(in.isShift(), Steps.DOWN));
            }
            int sequence = !moves && session.holds() ? take(event, type, session) : -1;
            if (type == PacketType.Play.Client.PUNCH || type == PacketType.Play.Client.ANIMATION) {
                session.beatAt = session.clock;
            }
            if (sequence >= 0) {
                event.setCancelled(true);
                // son jeu attend cette réponse pour oublier ce qu'il a cru changer
                event.getUser().sendPacket(new WrapperPlayServerAcknowledgeBlockChanges(sequence));
            }
        } catch (RuntimeException | LinkageError e) {
            manager.plugin().getLogger().log(Level.WARNING, "BuildStick : un clic n'a pas pu se lire", e);
        }
        if (!event.isCancelled() && read == null && event.getLastUsedWrapper() != null) {
            // on n'a fait que lire : PacketEvents le récrirait en entier
            event.setLastUsedWrapper(null);
        }
    }

    /** Rend le numéro du clic si le serveur ne doit pas le voir, sinon -1. */
    private int take(PacketReceiveEvent event, PacketType.Play.Client type, StickSession session) {
        long now = System.nanoTime();
        switch (type) {
            case INTERACT_ENTITY, ATTACK -> session.touchedAt = now;
            // un coup de bras que rien d'autre n'explique : un clic gauche dans le vide. Le serveur ne l'annonce pas toujours
            case PUNCH, ANIMATION -> {
                boolean alone = now - session.touchedAt >= SAME_CLICK && now - session.closeAt >= SAME_CLICK && now - session.farAt >= SAME_CLICK;
                if (session.canHold()) {
                    if (!session.button.swing(now) && alone) {
                        session.swing();
                    }
                } else if (alone && now - session.dugAt >= SAME_CLICK && now - Math.max(session.usedAt, Math.max(session.closeAt, session.farAt)) >= ITS_ARM) {
                    manager.leftClick(session, null, null);
                }
            }
            case PLAYER_BLOCK_PLACEMENT -> {
                WrapperPlayClientPlayerBlockPlacement click = new WrapperPlayClientPlayerBlockPlacement(event);
                Vector3i at = click.getBlockPosition();
                Vector3f on = click.getCursorPosition();
                Vector point = new Vector(at.getX() + on.getX(), at.getY() + on.getY(), at.getZ() + on.getZ());
                boolean main = click.getHand() == InteractionHand.MAIN_HAND;
                if (!session.far(point)) {
                    if (main) {
                        session.closeAt = now;
                        session.near();
                    }
                    return -1;
                }
                // seul un jeu modifié clique plus loin que son BuildStick ne porte : lire ce bloc chargerait son chunk
                if (main && session.reaches(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5)) {
                    session.farAt = now;
                    session.press(session.hand(), session.player().getWorld().getBlockAt(at.getX(), at.getY(), at.getZ()), face(click.getFaceId()), point, false, () -> false);
                }
                return click.getSequence();
            }
            case USE_ITEM -> {
                session.usedAt = now;
                WrapperPlayClientUseItem use = new WrapperPlayClientUseItem(event);
                if (use.getHand() != InteractionHand.MAIN_HAND) {
                    return -1;
                }
                if (now - session.touchedAt >= SAME_CLICK) {
                    session.hold();
                    if (now - session.closeAt >= SAME_CLICK && now - session.farAt >= SAME_CLICK) {
                        session.pressAir(use.getYaw(), use.getPitch());
                    }
                }
                return use.getSequence();
            }
            case PLAYER_DIGGING -> {
                session.dugAt = now;
                WrapperPlayClientPlayerDigging dig = new WrapperPlayClientPlayerDigging(event);
                switch (dig.getAction()) {
                    case RELEASE_USE_ITEM, CANCEL_USE_ITEM -> session.release();
                    case START_DIGGING -> {
                        Vector3i at = dig.getBlockPosition();
                        // seul un jeu modifié creuse plus loin que son BuildStick ne porte
                        boolean reached = session.reaches(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5);
                        Block block = reached ? session.player().getWorld().getBlockAt(at.getX(), at.getY(), at.getZ()) : null;
                        if (session.canHold()) {
                            if (reached) {
                                session.digs(block, face(dig.getBlockFaceId()));
                            }
                            return dig.getSequence();
                        }
                        // ce clic ne dit pas où il touche le bloc : du milieu au coin, il y a moins d'un bloc
                        Vector middle = new Vector(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5);
                        Vector eyes = session.player().getEyeLocation().toVector();
                        double off = middle.distance(eyes);
                        if (off > 1 && session.far(middle.subtract(middle.clone().subtract(eyes).multiply(0.87 / off)))) {
                            if (reached) {
                                manager.leftClick(session, block, face(dig.getBlockFaceId()));
                            }
                            return dig.getSequence();
                        }
                    }
                    // le serveur n'a pas su qu'il commençait : il n'a pas à savoir la suite
                    case CANCELLED_DIGGING -> {
                        if (session.canHold() && session.button.stop()) {
                            event.setCancelled(true);
                        }
                    }
                    case FINISHED_DIGGING, CHANGE_DESTROY_DIRECTION -> {
                        if (session.canHold() && session.button.down(now)) {
                            return dig.getSequence();
                        }
                    }
                    case SWAP_ITEM_WITH_OFFHAND -> {
                        if (session.able()) {
                            event.setCancelled(true);
                            manager.menu(session, session.hand());
                        }
                    }
                    default -> {
                    }
                }
            }
            case PICK_ITEM_FROM_BLOCK -> {
                event.setCancelled(true);
                Vector3i at = new WrapperPlayClientPickItemFromBlock(event).getBlockPos();
                if (session.reaches(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5)) {
                    Block block = session.player().getWorld().getBlockAt(at.getX(), at.getY(), at.getZ());
                    session.ask(session.hand(), () -> session.sample(block));
                }
            }
            // le serveur lui mettrait en main le cadre, ou ce qu'il montre
            case PICK_ITEM_FROM_ENTITY -> {
                event.setCancelled(true);
                int entity = new WrapperPlayClientPickItemFromEntity(event).getEntityId();
                session.ask(session.hand(), () -> session.sample(entity));
            }
            default -> {
            }
        }
        return -1;
    }

    private static int bit(boolean on, int i) {
        return on ? 1 << i : 0;
    }

    private static BlockFace face(int id) {
        return switch (id) {
            case 0 -> BlockFace.DOWN;
            case 1 -> BlockFace.UP;
            case 2 -> BlockFace.NORTH;
            case 3 -> BlockFace.SOUTH;
            case 4 -> BlockFace.WEST;
            default -> BlockFace.EAST;
        };
    }

    /** Il réapparaît, ou son skin change : son jeu efface tout ce qu'il ne connaît que par nous. */
    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() == PacketType.Play.Server.RESPAWN) {
            UUID id = event.getUser().getUUID();
            if (id != null) {
                manager.wiped(id);
            }
        }
    }
}
