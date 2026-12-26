Attribute VB_Name = "VetNutri"
Option Explicit

@DESCRIPTION@
' Le logiciel VetNutri MP, ouvert, répond : la macro dépose un fichier de demande dans le dossier privé
' .vetnutri_mp/modules et attend la réponse. La base n'est jamais modifiée.

#If Mac Then
    ' Voir Script() : Office ne lit pas lui-même ce dossier sur Mac
#ElseIf VBA7 Then
    Private Declare PtrSafe Sub Sleep Lib "kernel32" (ByVal duree As Long)
#Else
    Private Declare Sub Sleep Lib "kernel32" (ByVal duree As Long)
#End If

Private Const TITRE As String = "VetNutri"
Private Const TITRE_FENETRE As String = "{{documents.fenetre.titre}}"
' Marque d'une valeur, d'une figure ou d'un tableau : vetnutri:code:nom ; le code désigne un animal et une consultation du document
Private Const MARQUE As String = "vetnutri:"
' Réglages du document : VetNutri_code = animal|consultation|libellé
Private Const VARIABLE As String = "VetNutri_"
Private Const COURANT As String = "VetNutriCourant"
' Étiquettes d'une forme de PowerPoint : une figure, un tableau (et sa forme), ou les valeurs écrites dans son texte
Private Const FIGURE As String = "VETNUTRI_FIGURE"
Private Const TABLEAU As String = "VETNUTRI_TABLEAU"
Private Const TABLEAU_FORME As String = "VETNUTRI_FORME"
Private Const ETIQUETTE As String = "VETNUTRI_VALEUR"

Private enAttente As Boolean
Private abandon As Boolean
Private numero As String
Private copies As String

' ================================================================================================
' Partie commune à Word et à PowerPoint : échange avec le logiciel
' ================================================================================================

Public Sub VetNutri_Actualiser()
    Relire "actualiser"
End Sub

Public Sub VetNutri_ChangerAnimal()
    Relire "animal"
End Sub

'<ruban>
Public Sub VetNutri_RubanInserer(control As IRibbonControl)
    VetNutri_Inserer
End Sub

Public Sub VetNutri_RubanActualiser(control As IRibbonControl)
    VetNutri_Actualiser
End Sub

Public Sub VetNutri_RubanChangerAnimal(control As IRibbonControl)
    VetNutri_ChangerAnimal
End Sub

'</ruban>
'<secours>
Private Sub AjouterBouton(ByVal barre As CommandBar, ByVal texte As String, ByVal commande As String)
    Dim bouton As CommandBarButton
    Set bouton = barre.Controls.Add(Type:=msoControlButton)
    bouton.Style = msoButtonCaption
    bouton.Caption = texte
    bouton.OnAction = commande
End Sub

'</secours>
Private Sub Relire(ByVal action As String)
    Dim doc As Object, reponse As Variant, bilan As String
    If Not Pret() Then Exit Sub
    On Error GoTo Echec
    Set doc = DocumentActif()
    If Elements(doc) = "" Then
        MsgBox "{{documents.macro.rien}}", vbInformation, TITRE
        Exit Sub
    End If
    reponse = Demander(doc, action)
    If Not IsEmpty(reponse) Then
        GarderDossiers doc, reponse
        DebutAnnulation
        bilan = MettreAJour(doc, reponse)
        FinAnnulation
        MsgBox bilan, vbInformation, TITRE
    End If
    Ranger
    Exit Sub
Echec:
    MsgBox Avec("{{documents.macro.echecMiseAJour}}", Err.Description), vbExclamation, TITRE
    Ranger
End Sub

' Vrai si une macro peut commencer : un document ouvert, pas d'autre demande en attente.
Private Function Pret() As Boolean
    If enAttente Then
        If MsgBox("{{documents.macro.abandonner}}", vbYesNo + vbQuestion, TITRE) = vbYes Then abandon = True
    ElseIf DocumentActif() Is Nothing Then
        MsgBox "{{documents.macro.sansFichier}}", vbInformation, TITRE
    Else
        Pret = True
    End If
End Function

' Rend les lignes de la réponse, chacune coupée en colonnes ; Empty si l'utilisateur renonce ou si le logiciel refuse
' (le message est alors montré).
Private Function Demander(ByVal doc As Object, ByVal action As String) As Variant
    Dim lignes As Variant, resultat() As Variant, i As Long, texte As String
    Demander = Empty
    texte = Interroger("module=@MODULE@" & vbLf & "action=" & action & vbLf & DossiersDuDocument(doc) & Elements(doc), action <> "actualiser")
    If texte = "" Then Exit Function
    lignes = Split(texte, vbLf)
    If lignes(0) = "ERREUR" Then MsgBox lignes(1), vbExclamation, TITRE
    If lignes(0) <> "OK" Or UBound(lignes) < 1 Then Exit Function
    ReDim resultat(1 To UBound(lignes))
    For i = 1 To UBound(lignes)
        resultat(i) = Split(lignes(i), vbTab)
    Next i
    Demander = resultat
End Function

' Dépose la demande et attend, sans bloquer le document. Vide si l'utilisateur abandonne ou si le logiciel ne s'ouvre pas.
Private Function Interroger(ByVal texte As String, ByVal fenetre As Boolean) As String
    Dim erreur As String
    ' Au hasard aussi : Word et PowerPoint peuvent demander au même instant
    Randomize
    numero = Format$(Now, "yyyymmddhhnnss") & IIf("@MODULE@" = "word", "1", "2") & Format$(Int(Rnd * 100000), "00000")
    copies = ""
    enAttente = True
    abandon = False
    On Error GoTo Echec
    Deposer numero & ".demande", Coder(texte)
    If Recue() Then
        Patienter IIf(fenetre, "{{documents.macro.choisissez}}", "{{documents.macro.lecture}}")
        Interroger = Decoder(Attendre(numero & ".reponse", 0, fenetre))
        If Interroger = "" Then
            Deposer numero & ".abandon", "oui"
        Else
            Revenir
        End If
    Else
        Retirer
    End If
Fin:
    enAttente = False
    Patienter ""
    On Error GoTo 0
    If erreur <> "" Then Err.Raise vbObjectError + 1, TITRE, erreur
    Exit Function
Echec:
    erreur = Err.Description
    If erreur = "" Then erreur = CStr(Err.Number)
    Resume Fin
End Function

' Vrai quand le logiciel a pris la demande. Fermé, il est lancé.
Private Function Recue() As Boolean
    Dim ouvert As Boolean
    ouvert = (Lire("ouvert.txt") <> "")
    If ouvert Then
        Recue = (Attendre(numero & ".recu", 10, False) <> "")
        If Recue Or abandon Then Exit Function
        If MsgBox("{{documents.macro.sansReponse}}", vbYesNo + vbQuestion, TITRE) <> vbYes Then Exit Function
    End If
    If OuvrirLogiciel() Then
        Patienter "{{documents.macro.ouverture}}"
        Recue = (Attendre(numero & ".recu", 90, False) <> "")
    End If
    If Not Recue And Not abandon Then MsgBox "{{documents.macro.ouvrir}}", vbInformation, TITRE
End Function

' Contenu du fichier dès qu'il existe ; vide si le délai (en secondes, 0 : sans limite) passe ou si l'utilisateur abandonne.
Private Function Attendre(ByVal fichier As String, ByVal secondes As Long, ByVal fenetre As Boolean) As String
    Dim debut As Double, ecoule As Double, devant As Boolean
    debut = Timer
    Do
        DoEvents
        Attendre = Lire(fichier)
        If Attendre <> "" Or abandon Then Exit Do
        If fenetre And Not devant Then devant = MettreDevant()
        ecoule = Timer - debut
        If ecoule < 0 Then ecoule = ecoule + 86400
        If secondes > 0 And ecoule > secondes Then Exit Do
        Pause
    Loop
End Function

' La fenêtre de choix peut s'ouvrir derrière le document. Vrai quand elle est trouvée.
Private Function MettreDevant() As Boolean
#If Mac Then
    MettreDevant = True
#Else
    On Error Resume Next
    AppActivate TITRE_FENETRE
    MettreDevant = (Err.Number = 0)
#End If
End Function

Private Sub Revenir()
    On Error Resume Next
    Application.Activate
End Sub

' Retire les fichiers de la demande, qui contiennent des données de la consultation. Le logiciel retire ceux d'une demande
' abandonnée.
Private Sub Ranger()
    Dim copie As Variant
    On Error Resume Next
    FinAnnulation
    If numero <> "" And Not abandon Then Retirer
    For Each copie In Split(copies, "|")
        If copie <> "" Then Kill copie
    Next copie
    copies = ""
    numero = ""
End Sub

#If Mac Then
' --- Mac : par le script VetNutri.applescript, installé avec le module -----------------------------

Private Function Script(ByVal commande As String, ByVal texte As String) As String
    Script = AppleScriptTask("VetNutri.applescript", commande, texte)
End Function

Private Function Lire(ByVal fichier As String) As String
    Lire = Script("lire", fichier)
End Function

Private Sub Deposer(ByVal fichier As String, ByVal texte As String)
    Script "deposer", fichier & "|" & texte
End Sub

Private Sub Retirer()
    Script "retirer", numero
End Sub

Private Function OuvrirLogiciel() As Boolean
    OuvrirLogiciel = (Script("ouvrir", "") <> "")
End Function

' Une figure, recopiée là où Office sait lire.
Private Function CheminFigure(ByVal fichier As String) As String
    Dim n As Integer, octets() As Byte
    CheminFigure = Script("maison", "") & "/Library/Group Containers/UBF8T346G9.Office/" & fichier
    octets = Octets64(Script("image", fichier))
    n = FreeFile
    Open CheminFigure For Binary Access Write As #n
    Put #n, , octets
    Close #n
    copies = copies & "|" & CheminFigure
End Function

Private Function Octets64(ByVal texte As String) As Byte()
    Const ALPHABET As String = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    Dim rang(0 To 255) As Long, lettres() As Byte, octets() As Byte, i As Long, j As Long, k As Long, n As Long
    For i = 1 To 64
        rang(Asc(Mid$(ALPHABET, i, 1))) = i - 1
    Next i
    texte = Replace(Replace(texte, vbCr, ""), vbLf, "")
    lettres = texte
    n = (Len(texte) \ 4) * 3
    ReDim octets(0 To n - 1)
    For i = 0 To UBound(lettres) - 7 Step 8
        k = rang(lettres(i)) * 262144 + rang(lettres(i + 2)) * 4096& + rang(lettres(i + 4)) * 64& + rang(lettres(i + 6))
        octets(j) = k \ 65536
        octets(j + 1) = (k \ 256) And 255
        octets(j + 2) = k And 255
        j = j + 3
    Next i
    If Right$(texte, 2) = "==" Then
        ReDim Preserve octets(0 To n - 3)
    ElseIf Right$(texte, 1) = "=" Then
        ReDim Preserve octets(0 To n - 2)
    End If
    Octets64 = octets
End Function

' Le script attend déjà un peu quand le fichier n'est pas là.
Private Sub Pause()
End Sub
#Else
' --- Windows ------------------------------------------------------------------------------------

Private Function Echange() As String
    Echange = Environ$("USERPROFILE") & "\.vetnutri_mp\modules\"
End Function

Private Function Lire(ByVal fichier As String) As String
    Dim n As Integer, texte As String
    On Error Resume Next
    If Dir$(Echange() & fichier) = "" Then Exit Function
    n = FreeFile
    Open Echange() & fichier For Input Access Read As #n
    If Err.Number <> 0 Then Exit Function
    Line Input #n, texte
    Close #n
    Lire = texte
End Function

' Écrit à côté puis renommé : le logiciel ne lit jamais une demande à moitié écrite.
Private Sub Deposer(ByVal fichier As String, ByVal texte As String)
    Dim n As Integer
    If Dir$(Echange(), vbDirectory) = "" Then Err.Raise vbObjectError + 1, TITRE, "{{documents.macro.ouvrir}}"
    n = FreeFile
    Open Echange() & numero & ".nouveau" For Output As #n
    Print #n, texte;
    Close #n
    Name Echange() & numero & ".nouveau" As Echange() & fichier
End Sub

Private Sub Retirer()
    On Error Resume Next
    Kill Echange() & numero & "*"
End Sub

' Le logiciel écrit son adresse dans programme.txt chaque fois qu'il s'ouvre.
Private Function OuvrirLogiciel() As Boolean
    Dim programme As String
    programme = Decoder(Lire("programme.txt"))
    If programme = "" Then Exit Function
    If Dir$(programme) = "" Then Exit Function
    Shell """" & programme & """", vbNormalFocus
    OuvrirLogiciel = True
End Function

Private Function CheminFigure(ByVal fichier As String) As String
    CheminFigure = Echange() & fichier
End Function

Private Sub Pause()
    Sleep 100
End Sub
#End If

' Texte réduit aux caractères simples, sur une ligne : \u00E9 pour « é ».
Private Function Coder(ByVal texte As String) As String
    Dim i As Long, c As Long, morceaux() As String
    If texte = "" Then Exit Function
    ReDim morceaux(1 To Len(texte))
    For i = 1 To Len(texte)
        c = AscW(Mid$(texte, i, 1)) And &HFFFF&
        If c < 32 Or c > 126 Or c = 92 Then
            morceaux(i) = "\u" & Right$("000" & Hex$(c), 4)
        Else
            morceaux(i) = Mid$(texte, i, 1)
        End If
    Next i
    Coder = Join(morceaux, "")
End Function

Private Function Decoder(ByVal texte As String) As String
    Dim morceaux As Variant, i As Long
    morceaux = Split(texte, "\u")
    For i = 1 To UBound(morceaux)
        morceaux(i) = ChrW$(CLng("&H" & Left$(morceaux(i), 4))) & Mid$(morceaux(i), 5)
    Next i
    Decoder = Join(morceaux, "")
End Function

Private Function Avec(ByVal texte As String, ParamArray valeurs() As Variant) As String
    Dim i As Long
    Avec = texte
    For i = 0 To UBound(valeurs)
        Avec = Replace(Avec, "%" & (i + 1) & "$s", CStr(valeurs(i)))
    Next i
End Function

Private Sub GarderDossiers(ByVal doc As Object, ByVal reponse As Variant)
    Dim ligne As Variant
    For Each ligne In reponse
        If ligne(0) = "dossier" Then
            EcrireVariable doc, VARIABLE & ligne(1), ligne(2) & "|" & ligne(3) & "|" & ligne(4)
        ElseIf ligne(0) = "courant" Then
            EcrireVariable doc, COURANT, ligne(1)
        End If
    Next ligne
End Sub

Private Function Bilan(ByVal reponse As Variant, ByVal valeurs As Long, ByVal figures As Long, ByVal tableaux As Long) As String
    Bilan = Liste(reponse, "dossier", 4, "") & vbCr & Avec("{{documents.macro.bilan}}", valeurs, figures, tableaux) & _
        Liste(reponse, "absent", 2, "{{documents.macro.absents}}") & _
        Liste(reponse, "perdu", 2, "{{documents.macro.perdus}}") & _
        Liste(reponse, "inconnu", 2, "{{documents.macro.inconnus}}")
End Function

' Une colonne des lignes d'une sorte, une par ligne, sous un titre ; rien s'il n'y en a pas.
Private Function Liste(ByVal reponse As Variant, ByVal sorte As String, ByVal colonne As Long, ByVal intitule As String) As String
    Dim ligne As Variant, n As Long
    For Each ligne In reponse
        If ligne(0) = sorte Then
            n = n + 1
            If n <= 12 Then Liste = Liste & vbCr & IIf(intitule = "", "", "- ") & ligne(colonne)
        End If
    Next ligne
    If n > 12 Then Liste = Liste & vbCr & Avec("{{documents.macro.autres}}", n - 12)
    If n > 0 And intitule <> "" Then Liste = vbCr & vbCr & intitule & Liste
End Function

' Rangées d'un tableau : une lettre (E en-tête, G intertitre, L ligne, T total, N note), puis les cellules.
Private Function Rangees(ByVal ligne As Variant) As Variant
    Rangees = Split(ligne(5), ChrW$(30))
End Function

Private Function Cellules(ByVal rangee As String) As Variant
    Cellules = Split(Mid$(rangee, 2), ChrW$(31))
End Function

' Forme d'un tableau : la lettre de chaque rangée, puis l'alignement de chaque colonne.
Private Function FormeTableau(ByVal ligne As Variant) As String
    Dim rangee As Variant
    For Each rangee In Rangees(ligne)
        FormeTableau = FormeTableau & Left$(rangee, 1)
    Next rangee
    FormeTableau = FormeTableau & "/" & ligne(4)
End Function

Private Function EstMarque(ByVal texte As String) As Boolean
    EstMarque = (Left$(texte, Len(MARQUE)) = MARQUE) And (UBound(Split(texte, ":")) >= 2)
End Function

Private Function Code(ByVal texte As String) As String
    Code = Split(texte, ":", 3)(1)
End Function

Private Function Nom(ByVal texte As String) As String
    Nom = Split(texte, ":", 3)(2)
End Function

Private Function LigneDe(ByVal reponse As Variant, ByVal sorte As String, ByVal balise As String) As Variant
    Dim ligne As Variant
    LigneDe = Empty
    For Each ligne In reponse
        If ligne(0) = sorte Then
            If ligne(1) = Code(balise) And ligne(2) = Nom(balise) Then
                LigneDe = ligne
                Exit Function
            End If
        End If
    Next ligne
End Function
