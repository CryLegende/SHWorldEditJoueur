package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** L'en-tête d'un modèle gardé : il se relit, se renomme sans toucher aux blocs, et un fichier abîmé se refuse. */
class ModelFileTest {

    private static final byte[] BODY = {1, 2, 3, 4, 5};

    private static byte[] file(int mark, String name, int sx, int sy, int sz, int size, String icon) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(mark);
        out.writeUTF(name);
        for (int n : new int[] {sx, sy, sz, size}) {
            out.writeInt(n);
        }
        out.writeUTF(icon);
        out.write(BODY);
        return bytes.toByteArray();
    }

    private static DataInputStream in(byte[] file) {
        return new DataInputStream(new ByteArrayInputStream(file));
    }

    private static final int MARK = 0x53484D31;

    @Test
    void unNouveauNomNeToucheARienDAutre() throws IOException {
        DataInputStream renamed = in(ModelFile.renamed(in(file(MARK, "Modèle 1", 5, 4, 7, 74, "OAK_PLANKS")), "Ma cabane en été"));
        assertEquals(new ModelFile.Head("Ma cabane en été", 5, 4, 7, 74, Material.OAK_PLANKS), ModelFile.head(renamed));
        assertArrayEquals(BODY, renamed.readAllBytes());
    }

    @Test
    void unObjetQueLeJeuNeConnaitPlusNEmpecheRien() throws IOException {
        assertNull(ModelFile.head(in(file(MARK, "Vieux", 1, 1, 1, 1, "BLOC_D_AVANT"))).icon());
    }

    @Test
    void unFichierAbimeSeRefuse() throws IOException {
        byte[] whole = file(MARK, "Modèle 1", 5, 4, 7, 74, "OAK_PLANKS");
        assertThrows(IOException.class, () -> ModelFile.head(in(file(7, "Modèle 1", 5, 4, 7, 74, "OAK_PLANKS"))));
        assertThrows(IOException.class, () -> ModelFile.head(in(file(MARK, "Modèle 1", 0, 4, 7, 74, "OAK_PLANKS"))));
        assertThrows(IOException.class, () -> ModelFile.head(in(file(MARK, "Modèle 1", 5, 4, 7, 2_000_000_000, "OAK_PLANKS"))));
        assertThrows(IOException.class, () -> ModelFile.head(in(java.util.Arrays.copyOf(whole, 12))));
        assertThrows(IOException.class, () -> ModelFile.head(in(new byte[0])));
    }

    @Test
    void lesMesuresSeLisentCommeCellesDUneZone() {
        assertEquals("5 × 7 × 4", ModelFile.Head.sizes(5, 4, 7));
        assertEquals("5 × 7", ModelFile.Head.sizes(5, 1, 7));
        assertEquals("1", ModelFile.Head.sizes(1, 1, 1));
    }
}
