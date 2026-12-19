# Statuts d'un paiement, transitions et codes de refus

> Ticket CFL-28 · Source de vérité technique : `contracts/common/common.yaml`
> (`TransactionStatus`, `RefusalCode`). Ce document l'explique ; en cas de doute, le contrat fait foi.
> **Validé par :** Équipe A ☐ · Équipe B ☐ · Équipe C ☐

## 1. Les statuts

| Statut | Signification | Final ? | Argent |
|---|---|---|---|
| `EN_ATTENTE` | Paiement créé par l'acquéreur, pas encore de décision (ou réponse perdue / timeout). **Jamais considéré comme accepté.** | Non | Rien n'est débité |
| `OTP_REQUIRED` | L'émetteur demande le code à usage unique du porteur. L'acquéreur renvoie **le même `transactionId`** avec l'OTP. | Non | Rien n'est débité |
| `AUTORISEE` | L'émetteur a accepté : le montant est débité / réservé sur le compte du porteur. | Non | Débité chez l'émetteur |
| `REFUSEE` | Paiement refusé. Toujours accompagné d'un `refusalCode` (section 3). | **Oui** | Rien n'est débité |
| `ANNULEE` | Annulé avant capture (annulation client/commerçant, ou reversal du switch). | **Oui** | Débit annulé / libéré |
| `CAPTUREE` | Le commerçant encaisse réellement. Le paiement part dans le fichier de clearing du soir. | Non | Dû au commerçant |
| `REMBOURSEE` | Remboursé **en totalité** (un ou plusieurs remboursements partiels dont la somme = montant capturé). | **Oui** | Recrédité au porteur |

## 2. Transitions autorisées

```mermaid
stateDiagram-v2
    [*] --> EN_ATTENTE : acquéreur crée le paiement
    EN_ATTENTE --> OTP_REQUIRED : émetteur demande un OTP
    EN_ATTENTE --> AUTORISEE : émetteur accepte
    EN_ATTENTE --> REFUSEE : refus avec code
    EN_ATTENTE --> ANNULEE : annulation avant décision
    OTP_REQUIRED --> AUTORISEE : OTP correct et solde, plafonds OK
    OTP_REQUIRED --> REFUSEE : OTP invalide ou expiré, solde, plafond
    OTP_REQUIRED --> ANNULEE : le client abandonne
    AUTORISEE --> CAPTUREE : capture par le commerçant
    AUTORISEE --> ANNULEE : annulation avant capture (reversal)
    CAPTUREE --> CAPTUREE : remboursement partiel
    CAPTUREE --> REMBOURSEE : remboursement total
    REFUSEE --> [*]
    ANNULEE --> [*]
    REMBOURSEE --> [*]
```

| De | Vers | Déclencheur | Décidé par |
|---|---|---|---|
| — | `EN_ATTENTE` | Le client paie, création du `transactionId` (UUID) | acquirer-service (A) |
| `EN_ATTENTE` | `OTP_REQUIRED` | L'émetteur exige une authentification forte | issuer-service (C) |
| `EN_ATTENTE` | `AUTORISEE` | Carte OK + solde + plafonds, débit en une transaction | issuer-service (C) |
| `EN_ATTENTE` | `REFUSEE` | Fraude ou banque indisponible | switch-service (B) |
| `EN_ATTENTE` | `REFUSEE` | Carte bloquée/expirée, solde, plafond | issuer-service (C) |
| `EN_ATTENTE` | `ANNULEE` | Annulation avant toute décision → reversal | acquirer-service (A) via switch (B) |
| `OTP_REQUIRED` | `AUTORISEE` | OTP correct, puis solde + plafonds OK, débit | issuer-service (C) |
| `OTP_REQUIRED` | `REFUSEE` | OTP faux/expiré (`OTP_INVALIDE`), ou solde/plafond, ou timeout | issuer-service (C) / switch (B) |
| `OTP_REQUIRED` | `ANNULEE` | Le client abandonne la saisie de l'OTP | acquirer-service (A) |
| `AUTORISEE` | `CAPTUREE` | Le commerçant capture | acquirer-service (A) |
| `AUTORISEE` | `ANNULEE` | Annulation avant capture → reversal, l'émetteur libère l'argent | acquirer (A) → switch (B) → issuer (C) |
| `CAPTUREE` | `CAPTUREE` | Remboursement partiel (le montant remboursé augmente) | acquirer-service, module merchant (A) |
| `CAPTUREE` | `REMBOURSEE` | Les remboursements atteignent le montant capturé | acquirer-service, module merchant (A) |

### Règles

1. **Toute transition absente du tableau est refusée par le code** (exception métier, pas de mise à jour).
   Exemples interdits : `REFUSEE → AUTORISEE`, `CAPTUREE → ANNULEE` (il faut rembourser), `EN_ATTENTE → CAPTUREE`,
   `AUTORISEE → EN_ATTENTE`.
2. `REFUSEE`, `ANNULEE`, `REMBOURSEE` sont **finaux** : plus aucune transition.
3. `EN_ATTENTE` et `OTP_REQUIRED` ne valent **jamais** acceptation : sans réponse, le paiement n'est pas accepté.
4. Même `transactionId` reçu deux fois → même réponse, aucun nouveau changement de statut (idempotence).
5. Un remboursement partiel laisse le paiement `CAPTUREE` ; `REMBOURSEE` seulement quand
   montant remboursé = montant capturé. Le cumul ne peut jamais dépasser le montant capturé.
6. `REMBOURSEE` n'est jamais publié dans `transaction.status.changed` (calculé par le module merchant d'acquirer-service).

## 3. Codes de refus

Présents **uniquement** quand `status = REFUSEE`. Les frontends affichent le libellé, jamais le code brut.

| Code | Libellé affiché au client | Signification | Décidé par | Nouvel essai utile ? |
|---|---|---|---|---|
| `SOLDE_INSUFFISANT` | Solde insuffisant | Le compte (ou la carte prépayée) ne couvre pas le montant | issuer-service (C) | Oui, après approvisionnement |
| `CARTE_BLOQUEE` | Carte bloquée, contactez votre banque | Carte bloquée, en opposition ou clôturée (réponse de card-service) | issuer-service (C), d'après card-service | Non |
| `CARTE_EXPIREE` | Carte expirée | Date d'expiration dépassée ou incorrecte, carte virtuelle expirée/déjà utilisée | issuer-service (C), d'après card-service | Non |
| `PLAFOND_DEPASSE` | Plafond de paiement dépassé | Plafond journalier/mensuel ou montant max de la carte virtuelle | issuer-service (C) | Oui, plus tard ou montant inférieur |
| `OTP_INVALIDE` | Code de confirmation invalide ou expiré | OTP faux ou expiré | issuer-service (C) | Oui, en relançant un nouveau paiement |
| `SUSPICION_FRAUDE` | Paiement refusé pour raison de sécurité | fraud-service a répondu `DENY` (fréquence, montant, pays). Le motif exact n'est **pas** montré au client | switch-service (B) | Non |
| `BANQUE_INDISPONIBLE` | Banque momentanément indisponible, réessayez | L'émetteur n'a pas répondu dans les 3 s (timeout → reversal) ou est hors service, ou fraud-service (contrôle fraude ou jeton) n'a pas répondu. Chez l'émetteur : card-service n'a pas répondu, le compte est resté occupé, ou l'annulation est arrivée avant l'autorisation | switch-service (B) / issuer-service (C) | Oui, en relançant un nouveau paiement (pour un remboursement : le même `refundId`) |

Correspondance détaillée card-service → code de refus : voir l'en-tête de `contracts/card-service.provides-to.issuer-service.yaml`.

## 4. Points à trancher à l'atelier contrats

- [ ] OTP faux : refus immédiat (`OTP_INVALIDE`, proposé ici) ou 3 essais avant refus ?
- [ ] Durée de validité de l'OTP (proposé : 5 minutes).
- [ ] Ajouter `CARTE_INCONNUE` et `CVV_INVALIDE` à `RefusalCode` ?
- [ ] Code de refus quand card-service est indisponible.

