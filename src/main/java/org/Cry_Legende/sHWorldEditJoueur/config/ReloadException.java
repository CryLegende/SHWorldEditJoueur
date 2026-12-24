package org.Cry_Legende.sHWorldEditJoueur.config;

import org.Cry_Legende.socle.FichierYaml;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Fichier YAML illisible pendant un reload : nom du fichier, ligne et problème, sans rien appliquer.
 */
public final class ReloadException extends Exception {

    private final String file;
    private final int line;
    private final String problem;

    private ReloadException(String file, int line, String problem) {
        super(file + (line > 0 ? ", ligne " + line : "") + " : " + problem);
        this.file = file;
        this.line = line;
        this.problem = problem;
    }

    /** Lit un fichier YAML sans rien appliquer. Un fichier absent est bon : celui du jar sera créé. */
    public static void check(Path file) throws ReloadException {
        String name = file.getFileName().toString();
        try {
            if (Files.exists(file)) {
                FichierYaml.lire(name, Files.readString(file, StandardCharsets.UTF_8));
            }
        } catch (FichierYaml.Illisible e) {
            throw new ReloadException(name, e.ligne(), e.probleme());
        } catch (CharacterCodingException e) {
            throw new ReloadException(name, 0, "pas enregistré en UTF-8, ses accents sont illisibles");
        } catch (IOException e) {
            throw new ReloadException(name, 0, "lecture impossible, " + e.getMessage());
        }
    }

    public String file() {
        return file;
    }

    public String line() {
        return line > 0 ? String.valueOf(line) : "?";
    }

    public String problem() {
        return problem;
    }
}
