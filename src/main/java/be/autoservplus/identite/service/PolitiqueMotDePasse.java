package be.autoservplus.identite.service;

import be.autoservplus.common.exception.RefusTraduit;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * La règle de mot de passe du projet, en un seul endroit, alignée sur le NIST
 * SP 800-63B-4.
 *
 * <p><b>Un seul porteur pour deux appelants.</b> Le validateur du formulaire
 * ({@code @MotDePasseSolide}) et les services qui posent un mot de passe l'appliquent
 * tous deux : le formulaire pour afficher le refus a côté du champ, le service pour
 * qu'aucun chemin (appel direct, futur écran, test) ne pose un mot de passe hors
 * règle. Deux copies avaient divergé : les services gardaient un plancher de douze
 * caractères quand le formulaire en exigeait quinze.</p>
 *
 * <p><b>Longueur, pas composition.</b> Quinze caractères au minimum (le mot de passe
 * est l'unique facteur des membres) et aucune règle de composition, qui produit des
 * mots de passe prévisibles. Puis la liste embarquée des mots de passe fréquents, puis
 * le service de compromission.</p>
 *
 * <p>Écart assumé au cahier des charges (F1). Le CdC demandait dix caractères,
 * quatre classes (majuscule, minuscule, chiffre, caractère spécial) et un captcha. La
 * règle suit le NIST SP 800-63B-4 (§3.1.1.2) : les règles de composition produisent des
 * mots de passe prévisibles, qu'on finit par noter, et une liste de refus atteint le but
 * qu'elles manquent. Le captcha est remplacé par trois couches dont aucune ne suffit
 * seule : champ piège et délai minimal ({@code PiegeAntiBot}), Turnstile vérifié côté
 * serveur, plafond par IP.</p>
 *
 * <p><b>Le maximum se compte en octets UTF-8 : 72.</b> BCrypt n'en lit pas davantage,
 * et la version de Spring Security employée refuse au-delà par une exception. Un mot
 * de passe de cent caractères passait le formulaire puis échouait au hachage. Une
 * limite en caractères ne suffit pas : une lettre accentuée occupe deux octets, certains
 * symboles trois ou quatre. Soixante-douze caractères sans accent restent acceptes, au-
 * dessus des 64 que le NIST demande d'admettre. Une phrase très accentuée l'est moins,
 * écart assume plutôt que de tronquer en silence ce que l'utilisateur a choisi.</p>
 */
@Component
public class PolitiqueMotDePasse {

    public static final int MINIMUM_CARACTERES = 15;
    public static final int MAXIMUM_OCTETS = 72;

    /** Code de la règle CdC, porté par le refus pour la traçabilité. */
    private static final String REGLE = "RM-02";

    /**
     * {@code REFUSE} réunit trop court, frequent et compromis : un message unique, faute
     * de quoi l'écran dirait à un attaquant qu'une chaîne figure dans une fuite connue.
     * {@code TROP_LONG} a le sien : la longueur n'apprend rien à personne.
     */
    public enum Verdict { CONFORME, REFUSE, TROP_LONG }

    private final MotsDePasseCourants courants;
    private final VerificateurCompromission compromission;

    public PolitiqueMotDePasse(MotsDePasseCourants courants,
                               VerificateurCompromission compromission) {
        this.courants = courants;
        this.compromission = compromission;
    }

    public Verdict evaluer(String saisi) {
        // La forme normalisée est celle qui sera hachée (EncodeurNormalise) : c'est elle
        // que la politique mesure, plafond de 72 octets compris, et non la saisie brute.
        String motDePasse = saisi == null ? null : EncodeurNormalise.normaliser(saisi);
        // En points de code, comme le NIST le demande (§3.1.1.2) : length() compte les
        // unités UTF-16, et un emoji, qui en occupe deux, y compterait double.
        if (motDePasse == null
                || motDePasse.codePointCount(0, motDePasse.length()) < MINIMUM_CARACTERES) {
            return Verdict.REFUSE;
        }
        if (motDePasse.getBytes(StandardCharsets.UTF_8).length > MAXIMUM_OCTETS) {
            return Verdict.TROP_LONG;
        }
        // La liste embarquée d'abord : elle tranche sans appel réseau, et ce qu'elle
        // refuse n'a pas besoin d'être soumis à un tiers.
        if (courants.estCourant(motDePasse) || compromission.estCompromis(motDePasse)) {
            return Verdict.REFUSE;
        }
        return Verdict.CONFORME;
    }

    /**
     * Garde des services : lève le refus traduit si la règle n'est pas respectée.
     *
     * @throws RefusTraduit mot de passe trop court, fréquent, compromis, ou trop long
     */
    public void exiger(String motDePasse) {
        switch (evaluer(motDePasse)) {
            case CONFORME -> { }
            case TROP_LONG -> throw new RefusTraduit(REGLE, "validation.motDePasse.tropLong",
                    "Le mot de passe depasse %d octets.".formatted(MAXIMUM_OCTETS));
            case REFUSE -> throw new RefusTraduit(REGLE, "validation.motDePasse.politique",
                    "Le mot de passe ne respecte pas la politique : au moins %d caracteres, "
                            .formatted(MINIMUM_CARACTERES)
                            + "ni frequent ni apparu dans une fuite connue.");
        }
    }
}
