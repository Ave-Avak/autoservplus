package be.autoservplus.vente.domain;

import java.time.LocalDate;
import java.util.Objects;

/**
 * Un remboursement fait par le garage depuis son compte bancaire, tel qu'il le note : la date et
 * la référence du virement, et la date de l'accord exprès du client. Aucun IBAN : le garage le
 * tient de sa banque, l'application n'en a pas besoin pour prouver le geste.
 *
 * @param le         jour du virement, dans le fuseau du garage
 * @param reference  référence du virement, telle que la banque du garage la donne
 * @param accordLe   jour où le client a accepté d'être remboursé par virement, sans frais
 */
public record VirementClient(LocalDate le, String reference, LocalDate accordLe) {

    public static final int REFERENCE_MAX = 100;

    public VirementClient {
        Objects.requireNonNull(le, "le");
        Objects.requireNonNull(accordLe, "accordLe");
        reference = reference == null ? "" : reference.strip();
        if (reference.isEmpty() || reference.length() > REFERENCE_MAX) {
            throw new IllegalArgumentException("Référence du virement obligatoire, de 100 caractères au plus.");
        }
        if (accordLe.isAfter(le)) {
            throw new IllegalArgumentException("L'accord du client précède le virement.");
        }
    }
}
