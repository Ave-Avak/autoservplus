package be.autoservplus.facturation.service;

import be.autoservplus.common.pdf.PolicesPdf;
import be.autoservplus.facturation.service.dto.DocumentFacture;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.context.MessageSource;

import java.awt.Color;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Currency;
import java.util.Locale;

/**
 * Primitives de composition partagées par les documents PDF (facture, avoir, devis) : couleurs de
 * la charte, cellules, formatage des montants et des dates.
 *
 * <p>Extraites de {@code GenerateurPdfFacture} quand la note de crédit est arrivée.
 * Une facture et un avoir sont deux documents différents (titre, mentions légales,
 * blocs de référence) mais ils doivent se ressembler au pixel près : même bandeau,
 * même tableau, même pied. Dupliquer ces trente lignes aurait garanti qu'elles
 * divergent à la première retouche de charte, et un client qui reçoit une facture et
 * son avoir les compare côte à côte.</p>
 *
 * <p>Seules les <b>primitives</b> sont mises en commun, pas la structure des
 * documents : factoriser plus haut aurait produit un générateur unique paramétré par
 * des drapeaux, moins lisible que deux compositions explicites.</p>
 *
 * <p>Publiques depuis le devis (F15), composé dans son propre module : un devis
 * remis au client doit ressembler à la facture qui le suivra.</p>
 *
 * <p>Couleurs et police de la charte : bleu marine {@code #1F3864}, gris, et Inter, incorporée
 * par {@link PolicesPdf}. Le document est au nom du garage, AutoServ+ n'y paraît qu'au bas de
 * chaque page, comme au pied du site.</p>
 */
public final class StylePdf {

    public static final Color BLEU_MARINE = new Color(0x1F, 0x38, 0x64);
    public static final Color GRIS_TEXTE = new Color(0x37, 0x41, 0x51);
    public static final Color GRIS_FOND = new Color(0xF9, 0xFA, 0xFB);
    public static final Color GRIS_BORDURE = new Color(0xE5, 0xE7, 0xEB);

    /**
     * Fuseau des dates imprimées. En dur et non issu de l'horloge : un document
     * comptable belge daté en heure belge, quel que soit le fuseau du serveur qui
     * le compose.
     */
    public static final ZoneId BRUXELLES = ZoneId.of("Europe/Brussels");

    private StylePdf() {
    }

    public static Font police(float taille, int style, Color couleur) {
        return PolicesPdf.police(taille, style, couleur);
    }

    /** Nom du logiciel, qui n'est pas traduit, imprimé après « Propulsé par ». */
    static final String LOGICIEL = "AutoServ+";

    /**
     * Mention du logiciel au bas de chaque page, centrée dans la marge du bas : « Propulsé par
     * AutoServ+ » dans la langue du document. Posée par un événement de page plutôt qu'en fin
     * de contenu, pour qu'un document de plusieurs pages la porte sur chacune.
     *
     * @param propulsePar libellé « Propulsé par » dans la langue du document
     */
    public static PdfPageEventHelper mentionDuLogiciel(String propulsePar) {
        Phrase mention = new Phrase(propulsePar + " " + LOGICIEL, police(7.5f, Font.NORMAL, GRIS_TEXTE));
        return new PdfPageEventHelper() {
            @Override
            public void onEndPage(PdfWriter writer, Document document) {
                ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_CENTER, mention,
                        (document.left() + document.right()) / 2, document.bottom() - 26, 0);
            }
        };
    }

    public static PdfPTable tableauInvisible(float[] largeurs) {
        PdfPTable table = new PdfPTable(largeurs);
        table.setWidthPercentage(100);
        return table;
    }

    public static PdfPCell celluleInvisible(Element contenu, int alignement) {
        PdfPCell cellule = new PdfPCell();
        cellule.addElement(contenu);
        cellule.setBorder(Rectangle.NO_BORDER);
        cellule.setHorizontalAlignment(alignement);
        cellule.setPadding(0);
        return cellule;
    }

    public static PdfPCell celluleEntete(String texte, int alignement) {
        PdfPCell cellule = new PdfPCell(new Phrase(texte, police(8, Font.BOLD, Color.WHITE)));
        cellule.setBackgroundColor(BLEU_MARINE);
        cellule.setHorizontalAlignment(alignement);
        cellule.setPadding(6);
        cellule.setBorderColor(BLEU_MARINE);
        return cellule;
    }

    public static PdfPCell cellule(String texte, int alignement) {
        PdfPCell cellule = new PdfPCell(new Phrase(texte, police(9, Font.NORMAL, GRIS_TEXTE)));
        cellule.setHorizontalAlignment(alignement);
        cellule.setPadding(6);
        cellule.setBorderColor(GRIS_BORDURE);
        return cellule;
    }

    public static PdfPCell celluleTotal(String texte, boolean accentue) {
        PdfPCell cellule = new PdfPCell(new Phrase(texte,
                police(accentue ? 11 : 9, accentue ? Font.BOLD : Font.NORMAL,
                        accentue ? BLEU_MARINE : GRIS_TEXTE)));
        cellule.setHorizontalAlignment(Element.ALIGN_RIGHT);
        cellule.setPadding(6);
        cellule.setBorderColor(GRIS_BORDURE);
        if (accentue) {
            cellule.setBackgroundColor(GRIS_FOND);
        }
        return cellule;
    }

    /**
     * Montant dans la locale du membre, devise forcée à l'euro : sans cette
     * contrainte, un document en anglais s'afficherait en dollars.
     */
    public static String montant(BigDecimal valeur, Locale locale) {
        NumberFormat format = NumberFormat.getCurrencyInstance(locale);
        format.setCurrency(Currency.getInstance("EUR"));
        return format.format(valeur);
    }

    public static String pourcentage(BigDecimal taux) {
        return taux.stripTrailingZeros().toPlainString() + " %";
    }

    public static String date(Instant instant, Locale locale) {
        return DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)
                .withLocale(locale)
                .format(instant.atZone(BRUXELLES));
    }

    /** Un jour déjà au fuseau du garage, l'échéance d'une facture d'atelier par exemple. */
    public static String date(LocalDate jour, Locale locale) {
        return DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).format(jour);
    }

    /** Date courte JJ/MM/AAAA, celle d'une référence citée dans une mention. */
    public static String dateCourte(Instant instant) {
        return DateTimeFormatter.ofPattern("dd/MM/yyyy").format(instant.atZone(BRUXELLES));
    }

    /**
     * Bloc « Véhicule » d'une facture d'atelier et de sa note de crédit : plaque, numéro de
     * châssis et kilométrage relevé, chacun sur sa ligne. Les deux derniers sont des mentions
     * obligatoires (arrêté royal du 30 septembre 2004, art. 1). Une ligne dont la valeur
     * manque, sur un document d'avant V89_2, ne s'imprime pas. Sans véhicule, le bloc est vide.
     */
    public static Paragraph blocVehicule(DocumentFacture.VehiculeDuDocument vehicule, MessageSource messages,
                                         Locale langue) {
        Paragraph bloc = new Paragraph();
        if (vehicule == null) {
            return bloc;
        }
        bloc.add(new Phrase(messages.getMessage("facture.vehicule", null, langue) + "\n",
                police(9, Font.BOLD, BLEU_MARINE)));
        StringBuilder lignes = new StringBuilder(
                messages.getMessage("facture.vehicule.plaque", new Object[]{vehicule.plaque()}, langue));
        if (vehicule.chassis() != null) {
            lignes.append('\n').append(
                    messages.getMessage("facture.vehicule.chassis", new Object[]{vehicule.chassis()}, langue));
        }
        if (vehicule.kilometrage() != null) {
            // Nombre rédigé ici et passé en texte : MessageFormat le grouperait à sa façon.
            lignes.append('\n').append(messages.getMessage("facture.vehicule.kilometrage",
                    new Object[]{NumberFormat.getIntegerInstance(langue).format(vehicule.kilometrage())}, langue));
        }
        bloc.add(new Phrase(lignes.toString(), police(9, Font.NORMAL, GRIS_TEXTE)));
        return bloc;
    }

    public static String nonNul(String valeur) {
        return valeur == null ? "" : valeur;
    }
}
