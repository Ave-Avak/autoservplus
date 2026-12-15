package be.autoservplus.intervention.service;

import be.autoservplus.config.IdentiteGarage;
import be.autoservplus.facturation.service.StylePdf;
import be.autoservplus.i18n.NomDePays;
import be.autoservplus.intervention.service.dto.DocumentCloture;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.util.List;

import static be.autoservplus.facturation.service.StylePdf.BLEU_MARINE;
import static be.autoservplus.facturation.service.StylePdf.GRIS_TEXTE;
import static be.autoservplus.facturation.service.StylePdf.cellule;
import static be.autoservplus.facturation.service.StylePdf.celluleEntete;
import static be.autoservplus.facturation.service.StylePdf.celluleInvisible;
import static be.autoservplus.facturation.service.StylePdf.date;
import static be.autoservplus.facturation.service.StylePdf.dateCourte;
import static be.autoservplus.facturation.service.StylePdf.mentionDuLogiciel;
import static be.autoservplus.facturation.service.StylePdf.nonNul;
import static be.autoservplus.facturation.service.StylePdf.police;
import static be.autoservplus.facturation.service.StylePdf.tableauInvisible;

/**
 * Composition du PDF du document de fin de travaux, remis au client à la clôture d'un
 * dossier d'atelier.
 *
 * <p>Ce document existe pour une mention : le numéro de châssis et le kilométrage relevé
 * au moment des travaux, que doit porter toute facture ou autre document établi pour des
 * travaux sur un véhicule (arrêté royal du 30 septembre 2004, art. 1, pris pour l'art. 5
 * de la loi du 11 juin 2004). Une prestation payée à la commande est facturée avant les
 * travaux : sa facture ne peut pas porter un kilométrage qui n'existe pas encore. Ce
 * document le porte à sa place, pour tout dossier, qu'une facture d'atelier le suive ou
 * non.</p>
 *
 * <p>Il n'est pas une facture et le dit : ni numéro de pièce comptable, ni prix, ni TVA.
 * Pour les montants, il renvoie aux factures par leur numéro. La mise en page reprend les
 * primitives de {@link StylePdf} : le client reçoit la facture et ce document ensemble.</p>
 */
@Component
public class GenerateurPdfCloture {

    private final MessageSource messages;
    private final IdentiteGarage garage;

    public GenerateurPdfCloture(MessageSource messages, IdentiteGarage garage) {
        this.messages = messages;
        this.garage = garage;
    }

    public byte[] engendrer(DocumentCloture document) {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        Document pdf = new Document(PageSize.A4, 42, 42, 42, 54);
        try {
            PdfWriter.getInstance(pdf, sortie).setPageEvent(mentionDuLogiciel(libelle(document, "site.propulse")));
            pdf.addTitle(libelle(document, "cloture.titre") + " " + document.numeroIntervention());
            pdf.addCreator(garage.raisonSociale());
            pdf.open();
            pdf.add(enTete(document));
            pdf.add(blocsIdentite(document));
            pdf.add(tableauDesTravaux(document));
            pdf.add(renvoisEtMentions(document));
        } catch (DocumentException e) {
            throw new IllegalStateException("Composition du document de fin de travaux %s impossible."
                    .formatted(document.numeroIntervention()), e);
        } finally {
            if (pdf.isOpen()) {
                pdf.close();
            }
        }
        return sortie.toByteArray();
    }

    /** Bandeau : le garage à gauche, l'identité du document à droite. */
    private PdfPTable enTete(DocumentCloture document) {
        IdentiteGarage emetteurDuDocument = garage.pour(document.locale());
        PdfPTable entete = tableauInvisible(new float[]{55, 45});
        entete.setSpacingAfter(24);

        Paragraph emetteur = new Paragraph();
        emetteur.add(new Phrase(emetteurDuDocument.denomination() + "\n", police(15, Font.BOLD, BLEU_MARINE)));
        emetteur.add(new Phrase(emetteurDuDocument.adresseLisible() + "\n" + emetteurDuDocument.pays() + "\n",
                police(9, Font.NORMAL, GRIS_TEXTE)));
        emetteur.add(new Phrase("%s %s\n%s %s".formatted(
                        libelle(document, "facture.emetteur.bce"), garage.numeroBce(),
                        libelle(document, "facture.emetteur.tva"), garage.numeroTva()),
                police(9, Font.NORMAL, GRIS_TEXTE)));
        entete.addCell(celluleInvisible(emetteur, Element.ALIGN_LEFT));

        Paragraph identite = new Paragraph();
        identite.add(new Phrase(libelle(document, "cloture.titre").toUpperCase(document.locale()) + "\n",
                police(16, Font.BOLD, BLEU_MARINE)));
        identite.add(new Phrase("%s %s\n".formatted(libelle(document, "facture.intervention"),
                document.numeroIntervention()), police(13, Font.BOLD, GRIS_TEXTE)));
        identite.add(new Phrase(libelle(document, "cloture.fin-des-travaux",
                        date(document.finDesTravaux(), document.locale())),
                police(9, Font.NORMAL, GRIS_TEXTE)));
        entete.addCell(celluleInvisible(identite, Element.ALIGN_RIGHT));
        return entete;
    }

    /** Le client à gauche, le véhicule et ses trois mentions à droite. */
    private PdfPTable blocsIdentite(DocumentCloture document) {
        PdfPTable bloc = tableauInvisible(new float[]{55, 45});
        bloc.setSpacingAfter(20);

        Paragraph client = new Paragraph();
        client.add(new Phrase(libelle(document, "cloture.client") + "\n", police(9, Font.BOLD, BLEU_MARINE)));
        client.add(new Phrase(document.client().nomComplet() + "\n", police(10, Font.NORMAL, GRIS_TEXTE)));
        String adresse = document.client().adresseLisible();
        if (adresse != null) {
            // Le pays du client est un texte saisi : il se rend dans la langue du document.
            client.add(new Phrase(adresse + "\n"
                            + nonNul(NomDePays.dans(document.client().pays(), document.locale())) + "\n",
                    police(9, Font.NORMAL, GRIS_TEXTE)));
        }
        bloc.addCell(celluleInvisible(client, Element.ALIGN_LEFT));

        Paragraph vehicule = StylePdf.blocVehicule(document.vehicule(), messages, document.locale());
        vehicule.add(new Phrase("\n" + document.designationVehicule(), police(9, Font.NORMAL, GRIS_TEXTE)));
        bloc.addCell(celluleInvisible(vehicule, Element.ALIGN_LEFT));
        return bloc;
    }

    /** Travaux exécutés : description et quantité, sans prix. */
    private PdfPTable tableauDesTravaux(DocumentCloture document) {
        PdfPTable table = new PdfPTable(new float[]{82, 18});
        table.setWidthPercentage(100);
        table.setSpacingAfter(16);
        for (String cle : List.of("cloture.colonne.travaux", "facture.colonne.quantite")) {
            table.addCell(celluleEntete(libelle(document, cle),
                    "cloture.colonne.travaux".equals(cle) ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT));
        }
        for (DocumentCloture.Travail travail : document.travaux()) {
            table.addCell(cellule(travail.mentionPieces() == null ? travail.libelle()
                    : travail.libelle() + "\n" + libelle(document, travail.mentionPieces()), Element.ALIGN_LEFT));
            table.addCell(cellule(travail.quantite(), Element.ALIGN_RIGHT));
        }
        return table;
    }

    /** Renvoi aux factures pour les montants, puis ce que le document est et n'est pas. */
    private Paragraph renvoisEtMentions(DocumentCloture document) {
        Paragraph mentions = new Paragraph();
        Font corps = police(9, Font.NORMAL, GRIS_TEXTE);
        if (document.factureCommande() != null) {
            mentions.add(new Phrase(libelle(document, "cloture.facture.commande", document.factureCommande().numero(),
                    dateCourte(document.factureCommande().emiseLe())) + "\n", corps));
        }
        if (document.factureAtelier() != null) {
            mentions.add(new Phrase(libelle(document, document.factureCommande() == null
                            ? "cloture.facture.atelier" : "cloture.facture.atelier.complement",
                    document.factureAtelier().numero(), dateCourte(document.factureAtelier().emiseLe())) + "\n",
                    corps));
        }
        if (document.factureCommande() == null && document.factureAtelier() == null) {
            mentions.add(new Phrase(libelle(document, "cloture.facture.aucune") + "\n", corps));
        }
        mentions.add(new Phrase("\n" + libelle(document, "cloture.mention.nature") + "\n",
                police(9, Font.BOLD, GRIS_TEXTE)));
        mentions.add(new Phrase(libelle(document, "cloture.mention.objet") + "\n\n",
                police(8, Font.NORMAL, GRIS_TEXTE)));
        IdentiteGarage emetteurDuDocument = garage.pour(document.locale());
        mentions.add(new Phrase("%s, %s %s%s, %s %s".formatted(
                        emetteurDuDocument.denomination(),
                        libelle(document, "facture.emetteur.bce"), garage.numeroBce(),
                        emetteurDuDocument.aUnRpm() ? ", " + emetteurDuDocument.rpm() : "",
                        libelle(document, "facture.emetteur.tva"), garage.numeroTva()),
                police(8, Font.NORMAL, GRIS_TEXTE)));
        return mentions;
    }

    private String libelle(DocumentCloture document, String cle, Object... arguments) {
        return messages.getMessage(cle, arguments, document.locale());
    }
}
