package be.autoservplus.rgpd.service.dto;

/**
 * Fichier produit par l'export du droit d'accès (F22) : son nom et son contenu.
 *
 * <p>Le nom est calculé par le service et non par le contrôleur : il porte la date
 * de génération, donc l'horloge injectée, donc une décision testable de façon
 * déterministe. Le contrôleur se contente de le poser dans l'en-tête
 * {@code Content-Disposition}.
 */
public record FichierExport(String nom, byte[] contenu) {
}
