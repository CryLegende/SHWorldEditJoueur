package org.Cry_Legende.sHWorldEditJoueur.config;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Deux clés du même nom dans un fichier : la seconde efface la première sans rien dire, et son texte disparaît du jeu. */
class ResourcesTest {

    @Test
    void uneCleUneFois() throws IOException {
        LoaderOptions strict = new LoaderOptions();
        strict.setAllowDuplicateKeys(false);
        for (String file : List.of("messages.yml", "buildsticks.yml", "config.yml", "plugin.yml")) {
            try (Reader in = Files.newBufferedReader(Path.of("src/main/resources", file))) {
                assertNotNull(new Yaml(new SafeConstructor(strict)).load(in), file);
            }
        }
    }
}
