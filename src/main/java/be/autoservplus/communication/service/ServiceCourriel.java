package be.autoservplus.communication.service;

import be.autoservplus.identite.domain.ChampCompte;
import be.autoservplus.identite.domain.Utilisateur;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Envoi des courriels transactionnels.
 *
 * <p>Le code métier dépend de cette interface, jamais d'un fournisseur particulier.
 * {@link CourrielSortant} rédige le message dans la langue du destinataire et le fait
 * partir après la validation de la transaction. Le transport est un reglage : un relais
 * SMTP, obligatoire sous {@code prod}, ou le journal sur les autres profils quand aucun
 * relais n'est configuré.</p>
 */
public interface ServiceCourriel {

    void envoyerVerificationAdresse(Utilisateur destinataire, String lienVerification);

    void envoyerReinitialisationMotDePasse(Utilisateur destinataire, String lienReinitialisation);

    /**
     * Envoye lorsqu'une réinitialisation est demandée pour un compte jamais active :
     * l'utilisateur croit avoir oublié son mot de passe alors qu'il n'a pas terminé
     * son inscription.
     */
    /**
     * Avertit le titulaire qu'une inscription a été tentée avec son adresse, sans jeton :
     * liens vers la connexion et vers la demande d'un nouveau mot de passe.
     */
    void envoyerAvisTentativeInscription(Utilisateur destinataire);

    void envoyerRappelVerification(Utilisateur destinataire, String lienVerification);

    /**
     * Le garage a confirmé la demande de rendez-vous du membre.
     *
     * @param agenda fichier iCalendar du rendez-vous (F38), ou {@code null} si sa
     *               production a échoué. Le courriel part <b>quand même</b> dans ce
     *               cas : la confirmation est l'information importante, le fichier
     *               n'en est que le confort, et priver le membre de la première
     *               parce que le second manque serait un mauvais échange.
     */
    void envoyerConfirmationRdv(Utilisateur destinataire, DetailsRdvCourriel rdv,
                                PieceJointeCourriel agenda);

    /** Le garage a refusé la demande de rendez-vous, avec un motif obligatoire. */
    void envoyerRefusRdv(Utilisateur destinataire, DetailsRdvCourriel rdv, String motif);

    /** Le garage annule un rendez-vous déjà confirme (panne, imprevu), motif obligatoire. */
    void envoyerAnnulationParLeGarage(Utilisateur destinataire, DetailsRdvCourriel rdv, String motif);

    /**
     * Accusé de réception d'une demande qui attend la réponse du garage, avec son
     * échéance de réponse enregistrée, dans le fuseau de l'atelier.
     */
    void envoyerAccuseDemandeRdv(Utilisateur destinataire, DetailsRdvCourriel rdv, ZonedDateTime echeance);

    /**
     * Accusé d'un rendez-vous confirmé d'office. Porte le fichier d'agenda comme toute
     * confirmation, sauf si sa rédaction a échoué ({@code agenda} nul).
     */
    void envoyerAccuseRdvConfirme(Utilisateur destinataire, DetailsRdvCourriel rdv,
                                  PieceJointeCourriel agenda);

    /** La demande est restée sans réponse jusqu'à son échéance : le créneau est libéré. */
    void envoyerExpirationRdv(Utilisateur destinataire, DetailsRdvCourriel rdv);

    /**
     * Relance au garage d'une demande toujours en attente à mi-délai, à l'adresse de
     * l'atelier et dans la langue par défaut de l'application.
     */
    void envoyerRelanceAuGarage(DetailsRdvCourriel rdv, String membre, ZonedDateTime echeance,
                                String cheminDetail);

    /**
     * Avis au garage d'une nouvelle demande, à l'adresse de l'atelier et dans la langue
     * par défaut de l'application. {@code cheminDetail} mène au détail du back-office.
     */
    void envoyerAvisNouvelleDemandeAuGarage(DetailsRdvCourriel rdv, String membre, boolean confirme,
                                            String cheminDetail);

    /** Rappel au membre avant un rendez-vous confirmé. */
    void envoyerRappelRdv(Utilisateur destinataire, DetailsRdvCourriel rdv);

    /**
     * Le garage a noté l'absence du membre à un rendez-vous qui exécutait une prestation payée
     * en ligne. Trois rédactions : nouvelle date à choisir, puis, à la deuxième absence sur le
     * véhicule, date à fixer avec le garage, avec ou sans mention du remboursement.
     */
    void envoyerAbsencePrestationPayee(Utilisateur destinataire, DetailsAbsenceCourriel absence);

    /**
     * Le garage a annulé une commande payée et l'a remboursée : montant, note de crédit et
     * motif écrit par le garage. {@code motifRefus} des détails porte ce motif.
     */
    void envoyerCommandeAnnuleeParLeGarage(DetailsRetractationCourriel details);

    /** Confirmation au membre de l'annulation qu'il vient de faire. */
    void envoyerAnnulationParLeMembre(Utilisateur destinataire, DetailsRdvCourriel rdv);

    /**
     * Le membre a déplacé son rendez-vous, confirmé d'office sur le nouveau créneau.
     * Porte le fichier d'agenda, sauf si sa rédaction a échoué ({@code agenda} nul).
     */
    void envoyerModificationRdvConfirmee(Utilisateur destinataire, DetailsRdvCourriel ancien,
                                         DetailsRdvCourriel nouveau, PieceJointeCourriel agenda);

    /**
     * Le membre a déplacé son rendez-vous, qui attend la réponse du garage jusqu'à
     * l'échéance enregistrée. Sans fichier d'agenda, comme toute demande en attente.
     */
    void envoyerModificationRdvEnAttente(Utilisateur destinataire, DetailsRdvCourriel ancien,
                                         DetailsRdvCourriel nouveau, ZonedDateTime echeance);

    /**
     * Le garage a déplacé le rendez-vous, désormais confirmé, avec son motif et son
     * téléphone : à moins de 24 heures, le membre ne peut plus l'annuler en ligne.
     * Porte le fichier d'agenda, sauf si sa rédaction a échoué ({@code agenda} nul).
     */
    void envoyerModificationParLeGarage(Utilisateur destinataire, DetailsRdvCourriel ancien,
                                        DetailsRdvCourriel nouveau, String motif, String telephone,
                                        PieceJointeCourriel agenda);

    /** Avis au garage d'un rendez-vous déplacé par le membre, comme l'avis d'une nouvelle demande. */
    void envoyerAvisModificationAuGarage(DetailsRdvCourriel ancien, DetailsRdvCourriel nouveau,
                                         String membre, boolean confirme, String cheminDetail);

    /**
     * Le garage a chiffré des travaux qui portent l'intervention a plus de 10 % du
     * devis initial : RM-15 exige l'accord exprès du membre avant de poursuivre.
     * C'est le canal dédié annoncé par RM-16 : le statut perçu reste « En cours »,
     * la demande passe par ce courriel et par l'écran de validation.
     */
    void envoyerDemandeValidationDepassement(Utilisateur destinataire,
                                             DetailsDepassementCourriel depassement);

    /**
     * L'intervention est terminée (F17) : le membre est invité à venir récupérer son
     * véhicule aux heures d'ouverture, et à déposer un avis. Envoye après commit de
     * la transition TERMINEE, jamais pendant : un courriel ne doit pas annoncer un
     * état qui pourrait encore être annule par un rollback.
     */
    void envoyerInterventionTerminee(DetailsInterventionTerminee details);

    /**
     * La commande est payée (F14) : confirmation du contrat conclu sur un support durable
     * (art. VI.46, § 7, CDE), avec les CGV acceptées et le formulaire type de
     * rétractation en pièces jointes. Envoyée après commit du passage à PAYEE, jamais
     * pendant la transaction.
     */
    void envoyerConfirmationCommande(DetailsConfirmationCommande details);

    /**
     * Une commande est payée et attend le garage (F14) : avis à l'adresse de l'atelier,
     * en français, après commit du passage à PAYEE. Rien sans adresse d'atelier.
     */
    void envoyerAvisCommandeAuGarage(DetailsCommandeGarage details);

    /**
     * Le garage a tranché une demande de rétractation (F30, RM-23), en l'acceptant
     * ou en la refusant. Envoye après commit de la décision.
     *
     * <p>Le refus est notifié autant que l'acceptation : le professionnel qui oppose
     * une exception au droit de rétractation doit en informer le consommateur, et un
     * membre laisse sans réponse ne saurait pas que son dossier a été traité.</p>
     *
     * <p>Le message <b>lie</b> vers le téléchargement de la note de crédit, il n'en
     * attache pas le binaire, même choix que pour la facture : un PDF en pièce
     * jointe échappe à l'authentification, se retrouve dans les sauvegardes de
     * messagerie du destinataire, et alourdit un envoi que le membre relira peut-être
     * jamais.</p>
     */
    void envoyerDecisionRetractation(DetailsRetractationCourriel details);

    /**
     * Accusé de réception d'une rétractation en ligne (CDE, art. VI.61/2, §4) : envoyé
     * dès la soumission, avant toute réponse du garage, avec le contenu de la
     * déclaration ainsi que la date et l'heure de sa soumission.
     */
    void envoyerAccuseRetractation(DetailsAccuseRetractationCourriel details);

    /**
     * Lien de confirmation envoyé à la NOUVELLE adresse (CdC 5.2.2). Tant qu'il n'est
     * pas suivi, le compte reste joignable à l'ancienne : une saisie erronée coûte un
     * courriel perdu, jamais l'accès au compte.
     */
    void envoyerConfirmationNouvelleAdresse(DetailsChangementEmailCourriel details,
                                            String lienConfirmation);

    /**
     * Avis envoyé à l'ANCIENNE adresse, sans lien d'action.
     *
     * <p>C'est le seul signal qu'une prise de contrôle laisse au titulaire légitime :
     * qui detourne un compte commence par en déplacer l'adresse, après quoi la
     * réinitialisation de mot de passe ne revient plus jamais à la victime. L'avis part
     * dès la DEMANDE et non à la bascule, averti après coup, le titulaire n'aurait
     * plus aucun moyen de reprendre la main.</p>
     *
     * <p>Aucun bouton d'annulation n'y figure : un lien d'annulation dans un courriel
     * est lui-même une action non authentifiée, donc une prise supplémentaire. Le
     * message invite a se connecter et à changer de mot de passe, ce qui suppose de
     * prouver son identité.</p>
     */
    void envoyerAvisChangementAdresse(DetailsChangementEmailCourriel details);

    /**
     * Le compte du membre a été supprimé à sa demande (F23, art. 17 RGPD). Envoyé
     * après commit de l'anonymisation.
     *
     * <p>Adresse et prénom viennent du <b>paramètre</b> et non d'un rechargement :
     * après anonymisation la ligne ne porte plus qu'un jeton non routable. Le service
     * les capture avant l'écrasement et les fait voyager jusqu'ici.</p>
     *
     * <p>Le message rappelle ce qui a été conservé et pourquoi : les documents
     * comptables, sept ans, article 60 du Code de la TVA. Une confirmation qui dirait
     * seulement « tout est effacé » serait fausse, et la personne découvrirait la
     * conservation au pire moment.</p>
     */
    void envoyerConfirmationSuppressionCompte(DetailsSuppressionCompteCourriel details);

    /**
     * Lien de définition du mot de passe d'un administrateur créé au back-office. Le
     * courriel ne porte JAMAIS de mot de passe : le compte naît sans secret utilisable,
     * et c'est le titulaire qui choisit le sien en suivant le lien.
     */
    void envoyerLienDefinitionMotDePasse(Utilisateur destinataire, String lien);

    /**
     * Le second facteur a échoué cinq fois et le compte est verrouillé. Un tel échec
     * suppose le mot de passe déjà connu : le titulaire doit le savoir, pour le changer.
     */
    void envoyerAvisVerrouillageSecondFacteur(Utilisateur destinataire, Instant jusqua);

    /**
     * Cinq mots de passe incorrects ont verrouillé le compte. Contrairement au second
     * facteur, rien ne prouve que le mot de passe soit connu : l'avis informe, et indique
     * la réinitialisation qui lève le verrou.
     */
    void envoyerAvisVerrouillageConnexion(Utilisateur destinataire, Instant jusqua);

    /** Un super-administrateur a réinitialisé le second facteur du titulaire. */
    void envoyerAvisReinitialisationSecondFacteur(Utilisateur destinataire);

    /**
     * Le mot de passe du titulaire vient de changer. L'avis ne porte ni lien ni jeton :
     * il prévient celui qui n'est pas à l'origine du changement, pour qu'il réagisse, et
     * n'ouvre rien à qui lirait sa boîte de réception. Rédigé dans la langue du compte.
     */
    void envoyerAvisMotDePasseModifie(Utilisateur destinataire, OrigineMotDePasse origine);

    /**
     * Un administrateur a modifié les coordonnées du titulaire, à sa demande. L'avis
     * nomme les champs sans leurs valeurs : un courriel lu par un tiers ne livre ni la
     * nouvelle adresse ni le nouveau numéro. Rédigé dans la langue du compte.
     */
    void envoyerAvisModificationCompte(Utilisateur destinataire, List<ChampCompte> champs);

    /**
     * Un paiement du membre est arrivé alors que sa commande était déjà annulée. L'avis
     * dit que la commande reste annulée et que le montant sera remboursé. Rédigé dans
     * la langue du compte.
     */
    void envoyerAvisPaiementApresAnnulation(Utilisateur destinataire, String numeroCommande,
                                            String montantTvac);

    /**
     * La commande est annulée faute de paiement à l'échéance (RM-21). L'avis dit qu'aucun
     * paiement n'a été reçu et mène au détail de la commande. Langue du compte.
     */
    void envoyerAvisCommandeExpiree(Utilisateur destinataire, String numeroCommande,
                                    UUID referenceCommande);

    /** Le paiement reçu après annulation vient d'être remboursé. Langue du compte. */
    void envoyerAvisRemboursementApresAnnulation(Utilisateur destinataire, String numeroCommande,
                                                 String montantTvac);

    /**
     * Le garage a remboursé par virement un paiement reçu après annulation, ou un remboursement
     * qui n'avait pas abouti chez le prestataire (V1003). Langue du compte.
     *
     * @param apresUnEchec vrai pour un remboursement non abouti, faux pour un paiement reçu après
     *                     l'annulation de sa commande
     */
    void envoyerAvisRemboursementParVirement(Utilisateur destinataire, String numeroCommande,
                                             String montantTvac, LocalDate virementLe,
                                             LocalDate accordLe, boolean apresUnEchec);

    /** Un remboursement accepté par le prestataire n'a pas abouti (V1003). Langue du compte. */
    void envoyerAvisRemboursementNonAbouti(Utilisateur destinataire, String numeroCommande,
                                           String montantTvac);

    /**
     * Prévient l'atelier qu'une demande de rétractation attend sa décision (F30). Le
     * remboursement est dû dans les quatorze jours de la demande (CDE, art. VI.50) : un
     * garage qui n'ouvre pas la file chaque jour ne doit pas le découvrir trop tard.
     */
    void envoyerAvisRetractationAuGarage(String numeroCommande, String membre, Instant soumiseLe);

    /** Prévient l'atelier qu'un paiement reçu sur une commande annulée attend son remboursement. */
    void envoyerAvisPaiementARembourserAuGarage(String numeroCommande, String montantTvac,
                                                String membre);

    /**
     * Le garage a répondu dans un fil (A26). Le courriel donne le numéro, le sujet et le lien
     * du fil, jamais le corps du message : une boîte aux lettres se lit sans le second
     * facteur de l'espace membre. Langue du compte.
     */
    void envoyerAvisReponseGarage(Utilisateur destinataire, String numeroFil, String sujet, UUID fil);

    /**
     * Un membre a écrit dans un fil, à l'adresse de l'atelier. Sans le corps du message, pour
     * la même raison que l'avis au membre.
     */
    void envoyerAvisMessageAuGarage(String numeroFil, String sujet, String membre, UUID fil);
}