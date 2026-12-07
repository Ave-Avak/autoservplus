package be.autoservplus.vente.domain;

/**
 * Comment un paiement a été rendu au client (V1003). Le prestataire d'abord, sur le moyen qui a
 * servi à payer : CDE art. VI.51, § 1, et l'article 7 des CGV le veulent. Le virement bancaire
 * seulement après un refus ou un échec du prestataire, avec l'accord exprès du client et sans
 * frais pour lui.
 */
public enum ModeRemboursement {
    PRESTATAIRE,
    VIREMENT
}
