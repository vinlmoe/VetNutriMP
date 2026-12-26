Attribute VB_Name = "VetNutri"
Option Explicit

' VetNutri MP : appeler dans un document Word les valeurs et les graphiques d'une consultation.
' Fichier écrit par vetnutriR::vn_installer_word(). Macros (Alt+F8) :
'   VetNutri_Inserer         une fenêtre où choisir l'animal, la consultation, puis un graphique ou une valeur
'   VetNutri_Actualiser      relit la base et met à jour ce qui a été inséré
'   VetNutri_ChangerAnimal   reprend le document pour un autre animal ou une autre consultation
'   VetNutri_Boutons         à lancer une fois : ces trois commandes en boutons, onglet « Compléments » du ruban
' La base est lue par R (paquet vetnutriR), en lecture seule.

#If Mac Then
    ' Macros refusées sur Mac, voir Pret()
#ElseIf VBA7 Then
    Private Declare PtrSafe Sub Sleep Lib "kernel32" (ByVal duree As Long)
#Else
    Private Declare Sub Sleep Lib "kernel32" (ByVal duree As Long)
#End If

Private Const PROGRAMME_R As String = "@RSCRIPT@"
Private Const TITRE As String = "VetNutri"
Private Const TITRE_FENETRE As String = "VetNutri : choisir"
' Balise d'une valeur, titre d'une figure : vetnutri:code:nom ; le code désigne un animal et une consultation du document
Private Const MARQUE As String = "vetnutri:"
' Réglages du document : VetNutri_code = animal|consultation|libellé
Private Const VARIABLE As String = "VetNutri_"
Private Const COURANT As String = "VetNutriCourant"

Private enAttente As Boolean
Private abandon As Boolean
Private dossier As String

' --- Macros -------------------------------------------------------------------------------------

Public Sub VetNutri_Inserer()
    Dim doc As Document, place As Range, reponse As Variant, ligne As Variant
    If Not Pret() Then Exit Sub
    On Error GoTo Echec
    Set doc = ActiveDocument
    Set place = Selection.Range
    reponse = Demander(doc, "choisir")
    If Not IsEmpty(reponse) Then
        GarderDossiers doc, reponse
        doc.Activate
        Application.UndoRecord.StartCustomRecord TITRE
        SortirDeLaValeur place
        For Each ligne In reponse
            If ligne(0) = "valeur" Then PoserValeur place, ligne
            If ligne(0) = "figure" Then PoserFigure place, ligne
        Next ligne
    End If
    Ranger
    Exit Sub
Echec:
    MsgBox "Insertion impossible : " & Err.Description, vbExclamation, TITRE
    Ranger
End Sub

Public Sub VetNutri_Actualiser()
    Relire "actualiser"
End Sub

Public Sub VetNutri_ChangerAnimal()
    Relire "animal"
End Sub

Public Sub VetNutri_Boutons()
    Dim barre As CommandBar
    CustomizationContext = NormalTemplate
    On Error Resume Next
    CommandBars(TITRE).Delete
    On Error GoTo 0
    Set barre = CommandBars.Add(Name:=TITRE, Temporary:=False)
    AjouterBouton barre, "VetNutri : insérer", "VetNutri_Inserer"
    AjouterBouton barre, "Actualiser", "VetNutri_Actualiser"
    AjouterBouton barre, "Changer d'animal", "VetNutri_ChangerAnimal"
    barre.Visible = True
    MsgBox "Les commandes sont dans l'onglet « Compléments » du ruban.", vbInformation, TITRE
End Sub

Private Sub AjouterBouton(ByVal barre As CommandBar, ByVal texte As String, ByVal commande As String)
    Dim bouton As CommandBarButton
    Set bouton = barre.Controls.Add(Type:=msoControlButton)
    bouton.Style = msoButtonCaption
    bouton.Caption = texte
    bouton.OnAction = commande
End Sub

Private Sub Relire(ByVal action As String)
    Dim doc As Document, reponse As Variant, bilan As String
    If Not Pret() Then Exit Sub
    On Error GoTo Echec
    Set doc = ActiveDocument
    If Elements(doc) = "" Then
        MsgBox "Ce document ne contient encore rien de VetNutri : commencez par la macro VetNutri_Inserer.", vbInformation, TITRE
        Exit Sub
    End If
    reponse = Demander(doc, action)
    If Not IsEmpty(reponse) Then
        GarderDossiers doc, reponse
        Application.UndoRecord.StartCustomRecord TITRE
        bilan = MettreAJour(doc, reponse)
        Application.UndoRecord.EndCustomRecord
        MsgBox bilan, vbInformation, TITRE
    End If
    Ranger
    Exit Sub
Echec:
    MsgBox "Mise à jour impossible : " & Err.Description, vbExclamation, TITRE
    Ranger
End Sub

' Vrai si une macro peut commencer : un document ouvert, pas d'autre fenêtre VetNutri en attente.
Private Function Pret() As Boolean
#If Mac Then
    MsgBox "Sur Mac, Word n'autorise pas une macro à lancer R. Employez un modèle à repères : vetnutriR::vn_remplir_word().", vbExclamation, TITRE
#Else
    If enAttente Then
        If MsgBox("VetNutri attend déjà une réponse. L'abandonner ?", vbYesNo + vbQuestion, TITRE) = vbYes Then abandon = True
    ElseIf Documents.Count = 0 Then
        MsgBox "Ouvrez d'abord un document.", vbInformation, TITRE
    Else
        Pret = True
    End If
#End If
End Function

' --- Insertion ----------------------------------------------------------------------------------

' Curseur resté dans une valeur déjà insérée : écrire après elle.
Private Sub SortirDeLaValeur(ByVal place As Range)
    Dim c As ContentControl
    Set c = place.ParentContentControl
    If Not c Is Nothing Then
        If EstMarque(c.Tag) Then place.SetRange c.Range.End + 1, c.Range.End + 1
    End If
End Sub

' Une valeur est un contrôle de contenu dont la balise porte le nom : elle se retrouve et se remplace,
' même déplacée ou mise en forme. Colonnes : valeur, code, clé, description, texte.
Private Sub PoserValeur(ByVal place As Range, ByVal ligne As Variant)
    Dim c As ContentControl
    Set c = place.ContentControls.Add(wdContentControlText, place)
    c.MultiLine = True
    c.Tag = MARQUE & ligne(1) & ":" & ligne(2)
    c.Title = Left$(ligne(3), 64)
    c.Range.Text = ligne(4)
    Selection.SetRange c.Range.End + 1, c.Range.End + 1
End Sub

' Une figure porte son nom dans son titre (Format de l'image, texte de remplacement).
' Colonnes : figure, code, nom, description, fichier, largeur en centimètres.
Private Sub PoserFigure(ByVal place As Range, ByVal ligne As Variant)
    Dim image As InlineShape
    Set image = place.InlineShapes.AddPicture(dossier & ligne(4), False, True, place)
    Redimensionner image, CentimetersToPoints(Val(ligne(5)))
    image.Title = MARQUE & ligne(1) & ":" & ligne(2)
    image.AlternativeText = ligne(3)
    Selection.SetRange image.Range.End, image.Range.End
End Sub

Private Sub Redimensionner(ByVal image As InlineShape, ByVal largeur As Single)
    Dim rapport As Single
    rapport = image.Height / image.Width
    image.LockAspectRatio = msoFalse
    image.Width = largeur
    image.Height = largeur * rapport
    image.LockAspectRatio = msoTrue
End Sub

' --- Mise à jour --------------------------------------------------------------------------------

' Texte, en-têtes, pieds de page, notes, zones de texte.
Private Function Parties(ByVal doc As Document) As Collection
    Dim recit As Range, partie As Range, toutes As Collection
    Set toutes = New Collection
    For Each recit In doc.StoryRanges
        Set partie = recit
        Do While Not partie Is Nothing
            toutes.Add partie
            Set partie = partie.NextStoryRange
        Loop
    Next recit
    Set Parties = toutes
End Function

' Ce que le document contient, une ligne par valeur et par figure.
Private Function Elements(ByVal doc As Document) As String
    Dim partie As Variant, c As ContentControl, image As InlineShape
    For Each partie In Parties(doc)
        For Each c In partie.ContentControls
            If EstMarque(c.Tag) Then Elements = Elements & "element=" & Code(c.Tag) & vbTab & "valeur" & vbTab & Nom(c.Tag) & vbCrLf
        Next c
        For Each image In partie.InlineShapes
            If EstMarque(image.Title) Then Elements = Elements & "element=" & Code(image.Title) & vbTab & "figure" & vbTab & Nom(image.Title) & vbCrLf
        Next image
    Next partie
End Function

' Écrit la réponse de R dans le document et rend le bilan à montrer.
Private Function MettreAJour(ByVal doc As Document, ByVal reponse As Variant) As String
    Dim partie As Variant, c As ContentControl, i As Long, ligne As Variant, faites As Long, images As Long
    For Each partie In Parties(doc)
        For Each c In partie.ContentControls
            If EstMarque(c.Tag) Then
                ligne = LigneDe(reponse, "valeur", c.Tag)
                If Not IsEmpty(ligne) Then
                    c.Range.Text = ligne(4)
                    faites = faites + 1
                End If
            End If
        Next c
        For i = partie.InlineShapes.Count To 1 Step -1
            If EstMarque(partie.InlineShapes(i).Title) Then
                ligne = LigneDe(reponse, "figure", partie.InlineShapes(i).Title)
                If Not IsEmpty(ligne) Then
                    RemplacerFigure partie.InlineShapes(i), ligne
                    images = images + 1
                End If
            End If
        Next i
    Next partie
    MettreAJour = Liste(reponse, "dossier", 4, "") & vbCr & faites & " valeur(s) et " & images & " figure(s) à jour." & _
        Liste(reponse, "absent", 2, "Sans donnée dans la consultation :") & _
        Liste(reponse, "perdu", 2, "Introuvables dans la base, laissés tels quels :") & _
        Liste(reponse, "inconnu", 2, "Copiés d'un autre document, laissés tels quels :")
End Function

' Même place et même largeur que l'ancienne image.
Private Sub RemplacerFigure(ByVal ancienne As InlineShape, ByVal ligne As Variant)
    Dim nouvelle As InlineShape, place As Range, largeur As Single, marqueAncienne As String
    largeur = ancienne.Width
    marqueAncienne = ancienne.Title
    Set place = ancienne.Range
    ancienne.Delete
    Set nouvelle = place.InlineShapes.AddPicture(dossier & ligne(4), False, True, place)
    Redimensionner nouvelle, largeur
    nouvelle.Title = marqueAncienne
    nouvelle.AlternativeText = ligne(3)
End Sub

' Une colonne des lignes d'une sorte, une par ligne, sous un titre ; rien s'il n'y en a pas.
Private Function Liste(ByVal reponse As Variant, ByVal sorte As String, ByVal colonne As Long, ByVal intitule As String) As String
    Dim ligne As Variant, n As Long
    For Each ligne In reponse
        If ligne(0) = sorte Then
            n = n + 1
            If n <= 12 Then Liste = Liste & vbCr & IIf(intitule = "", "", "- ") & ligne(colonne)
        End If
    Next ligne
    If n > 12 Then Liste = Liste & vbCr & "… et " & (n - 12) & " autre(s)"
    If n > 0 And intitule <> "" Then Liste = vbCr & vbCr & intitule & Liste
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

' --- Échange avec R -----------------------------------------------------------------------------

' Écrit la demande, attend R et rend ses lignes, chacune coupée en colonnes ; Empty si l'utilisateur renonce ou si R
' refuse (le message est alors montré). Fichiers en UTF-16, colonnes séparées par une tabulation.
Private Function Demander(ByVal doc As Document, ByVal action As String) As Variant
    Dim lignes As Variant, resultat() As Variant, i As Long
    Demander = Empty
    CreerDossier
    EcrireTexte dossier & "demande.txt", "module=word" & vbCrLf & "action=" & action & vbCrLf & _
        DossiersDuDocument(doc) & Elements(doc)
    If Not LancerR(action) Then Exit Function
    If Dir$(dossier & "reponse.txt") = "" Then
        MsgBox "R n'a pas répondu. Vérifiez que library(vetnutriR) fonctionne dans R, puis refaites vn_installer_word().", vbExclamation, TITRE
        Exit Function
    End If
    lignes = Split(LireTexte(dossier & "reponse.txt"), vbCrLf)
    If lignes(0) = "ERREUR" Then MsgBox lignes(1), vbExclamation, TITRE
    ' La première ligne est l'état, la dernière est vide
    If lignes(0) <> "OK" Or UBound(lignes) < 2 Then Exit Function
    ReDim resultat(1 To UBound(lignes) - 1)
    For i = 1 To UBound(lignes) - 1
        resultat(i) = Split(lignes(i), vbTab)
    Next i
    Demander = resultat
End Function

' Lance R sans fenêtre noire et attend sa fin sans bloquer Word. Faux si l'utilisateur abandonne.
' Aucun chemin d'échange sur la ligne de commande (accents du nom d'utilisateur).
Private Function LancerR(ByVal action As String) As Boolean
    Dim interpreteur As Object, devant As Boolean
    Set interpreteur = CreateObject("WScript.Shell")
    interpreteur.CurrentDirectory = dossier
    interpreteur.Run "cmd /c """"" & PROGRAMME_R & """ -e ""vetnutriR::vn_demande('demande.txt')"" & echo fini> fini.txt""", 0, False
    interpreteur.CurrentDirectory = Environ$("TEMP")
    enAttente = True
    abandon = False
    Application.StatusBar = IIf(action = "actualiser", "VetNutri : lecture de la base…", "VetNutri : choisissez dans la fenêtre qui s'ouvre…")
    On Error GoTo Fin
    Do While Dir$(dossier & "fini.txt") = "" And Not abandon
        DoEvents
        Sleep 100
        If Not devant Then
            If Dir$(dossier & "ouverte.txt") <> "" Then
                devant = True
                MettreDevant
            End If
        End If
    Loop
    LancerR = Not abandon
Fin:
    enAttente = False
    Application.StatusBar = ""
    If LancerR And devant Then Application.Activate
End Function

' La fenêtre peut s'ouvrir derrière Word.
Private Sub MettreDevant()
    On Error Resume Next
    AppActivate TITRE_FENETRE
End Sub

' Un dossier par action : elle peut être abandonnée sans gêner la suivante.
Private Sub CreerDossier()
    dossier = Environ$("TEMP") & "\vetnutri-" & Format$(Now, "yyyymmddhhnnss")
    If Dir$(dossier, vbDirectory) = "" Then MkDir dossier
    dossier = dossier & "\"
End Sub

' Retire les fichiers d'échange, qui contiennent des données de la consultation. Ceux d'une action abandonnée le seront
' par R, une prochaine fois.
Private Sub Ranger()
    On Error Resume Next
    ' Une insertion s'annule d'un seul Ctrl+Z
    If Application.UndoRecord.IsRecordingCustomRecord Then Application.UndoRecord.EndCustomRecord
    If abandon Or dossier = "" Then Exit Sub
    Kill dossier & "*.*"
    RmDir Left$(dossier, Len(dossier) - 1)
    dossier = ""
End Sub

Private Function LireTexte(ByVal fichier As String) As String
    Dim n As Integer, octets() As Byte, texte As String
    n = FreeFile
    Open fichier For Binary Access Read As #n
    ReDim octets(0 To LOF(n) - 1)
    Get #n, , octets
    Close #n
    texte = octets
    ' Sans le repère d'ordre des octets
    LireTexte = Mid$(texte, 2)
End Function

Private Sub EcrireTexte(ByVal fichier As String, ByVal texte As String)
    Dim n As Integer, octets() As Byte
    octets = ChrW$(&HFEFF) & texte
    n = FreeFile
    Open fichier For Binary Access Write As #n
    Put #n, , octets
    Close #n
End Sub

' --- Animaux et consultations gardés dans le document -------------------------------------------

Private Function DossiersDuDocument(ByVal doc As Document) As String
    Dim v As Variable
    For Each v In doc.Variables
        If v.Name = COURANT Then
            DossiersDuDocument = DossiersDuDocument & "courant=" & v.Value & vbCrLf
        ElseIf Left$(v.Name, Len(VARIABLE)) = VARIABLE Then
            DossiersDuDocument = DossiersDuDocument & "dossier=" & Mid$(v.Name, Len(VARIABLE) + 1) & vbTab & Join(Split(v.Value, "|", 3), vbTab) & vbCrLf
        End If
    Next v
End Function

Private Sub GarderDossiers(ByVal doc As Document, ByVal reponse As Variant)
    Dim ligne As Variant
    For Each ligne In reponse
        If ligne(0) = "dossier" Then
            EcrireVariable doc, VARIABLE & ligne(1), ligne(2) & "|" & ligne(3) & "|" & ligne(4)
        ElseIf ligne(0) = "courant" Then
            EcrireVariable doc, COURANT, ligne(1)
        End If
    Next ligne
End Sub

Private Sub EcrireVariable(ByVal doc As Document, ByVal nomVariable As String, ByVal valeur As String)
    Dim v As Variable
    For Each v In doc.Variables
        If v.Name = nomVariable Then
            v.Value = valeur
            Exit Sub
        End If
    Next v
    doc.Variables.Add nomVariable, valeur
End Sub

#If Mac Then
Private Sub Sleep(ByVal duree As Long)
End Sub
#End If
