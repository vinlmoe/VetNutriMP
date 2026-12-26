Attribute VB_Name = "VetNutri"
Option Explicit

' VetNutri MP : appeler dans un document Word les valeurs et les graphiques d'une consultation.
' Fichier écrit par vetnutriR::vn_installer_word(). Macros (Alt+F8) :
'   VetNutri_ChoisirAnimal     l'animal et la consultation dont parle le document
'   VetNutri_InsererValeur     une valeur à l'endroit du curseur
'   VetNutri_InsererGraphique  une figure à l'endroit du curseur
'   VetNutri_Actualiser        relit la base et met à jour ce qui a été inséré
' La base est lue par R (paquet vetnutriR), en lecture seule.

Private Const PROGRAMME_R As String = "@RSCRIPT@"
Private Const TITRE As String = "VetNutri"
Private Const MARQUE As String = "vetnutri:"
Private Const LIGNES_LISTE As Long = 15

' Animal et consultation lus en dernier : pas de nouvelle lecture entre deux insertions
Private dejaLu As String

' --- Macros -------------------------------------------------------------------------------------

Public Sub VetNutri_ChoisirAnimal()
    Dim nom As String, jour As String
    nom = Trim$(InputBox("Nom ou numéro de dossier de l'animal :", TITRE, Reglage("Animal")))
    If nom = "" Then Exit Sub
    jour = Trim$(InputBox("Date de la consultation (jj/mm/aaaa)." & vbCr & "Vide : la dernière consultation.", TITRE, Reglage("Consultation")))
    If Not LireBase(nom, jour) Then Exit Sub
    EcrireReglage "Animal", nom
    EcrireReglage "Consultation", jour
    MsgBox MettreAJour(), vbInformation, TITRE
End Sub

Public Sub VetNutri_InsererValeur()
    Dim choix As Variant
    If Not AnimalPret() Then Exit Sub
    choix = Choisir("valeurs.txt", "Valeur à insérer (exemples : poids, besoin, protéines) :", "poids")
    If IsEmpty(choix) Then Exit Sub
    On Error GoTo Echec
    PoserValeur choix
    Exit Sub
Echec:
    MsgBox "Insertion impossible à cet endroit : " & Err.Description, vbExclamation, TITRE
End Sub

Public Sub VetNutri_InsererGraphique()
    Dim choix As Variant
    If Not AnimalPret() Then Exit Sub
    choix = Choisir("figures.txt", "Graphique à insérer. Vide : voir la liste.", "")
    If IsEmpty(choix) Then Exit Sub
    On Error GoTo Echec
    PoserFigure choix
    Exit Sub
Echec:
    MsgBox "Insertion impossible à cet endroit : " & Err.Description, vbExclamation, TITRE
End Sub

Public Sub VetNutri_Actualiser()
    If Reglage("Animal") = "" Then
        VetNutri_ChoisirAnimal
        Exit Sub
    End If
    If LireBase(Reglage("Animal"), Reglage("Consultation")) Then MsgBox MettreAJour(), vbInformation, TITRE
End Sub

' --- Insertion et mise à jour -------------------------------------------------------------------

' Une valeur est un contrôle de contenu dont la balise porte la clé : elle se retrouve et se remplace,
' même déplacée ou mise en forme.
Private Sub PoserValeur(ByVal valeur As Variant)
    Dim c As ContentControl
    Set c = ActiveDocument.ContentControls.Add(wdContentControlText, Selection.Range)
    c.MultiLine = True
    c.Tag = MARQUE & valeur(0)
    c.Title = Left$(valeur(1), 64)
    c.Range.Text = valeur(2)
    Selection.SetRange c.Range.End + 1, c.Range.End + 1
End Sub

' Une figure porte sa clé dans son titre (Format de l'image, texte de remplacement).
Private Sub PoserFigure(ByVal figure As Variant)
    Dim image As InlineShape, largeur As Single
    Set image = ActiveDocument.InlineShapes.AddPicture(Dossier() & "figures\" & figure(0) & ".png", False, True, Selection.Range)
    With Selection.Sections(1).PageSetup
        largeur = .PageWidth - .LeftMargin - .RightMargin
    End With
    If image.Width > largeur Then Redimensionner image, largeur
    image.Title = MARQUE & figure(0)
    image.AlternativeText = figure(1)
End Sub

Private Sub Redimensionner(ByVal image As InlineShape, ByVal largeur As Single)
    Dim rapport As Single
    rapport = image.Height / image.Width
    image.LockAspectRatio = msoFalse
    image.Width = largeur
    image.Height = largeur * rapport
    image.LockAspectRatio = msoTrue
End Sub

' Remplace chaque valeur et chaque figure du document (texte, en-têtes, pieds de page, notes).
Private Function MettreAJour() As String
    Dim valeurs As Variant, figures As Variant, ligne As Variant
    Dim recit As Range, partie As Range, c As ContentControl, i As Long
    Dim faites As Long, images As Long, absentes As String, cle As String
    valeurs = Tableau("valeurs.txt")
    figures = Tableau("figures.txt")
    For Each recit In ActiveDocument.StoryRanges
        Set partie = recit
        Do While Not partie Is Nothing
            For Each c In partie.ContentControls
                If Left$(c.Tag, Len(MARQUE)) = MARQUE Then
                    cle = Mid$(c.Tag, Len(MARQUE) + 1)
                    ligne = LigneDe(valeurs, cle)
                    If IsEmpty(ligne) Then
                        absentes = absentes & vbCr & "- " & cle
                    Else
                        c.Range.Text = ligne(2)
                        faites = faites + 1
                    End If
                End If
            Next c
            For i = partie.InlineShapes.Count To 1 Step -1
                If Left$(partie.InlineShapes(i).Title, Len(MARQUE)) = MARQUE Then
                    cle = Mid$(partie.InlineShapes(i).Title, Len(MARQUE) + 1)
                    ligne = LigneDe(figures, cle)
                    If IsEmpty(ligne) Then absentes = absentes & vbCr & "- figure " & cle
                    RemplacerFigure partie.InlineShapes(i), cle, IsEmpty(ligne)
                    images = images + 1
                End If
            Next i
            Set partie = partie.NextStoryRange
        Loop
    Next recit
    MettreAJour = DerniereLecture() & vbCr & faites & " valeur(s) et " & images & " figure(s) à jour."
    If absentes <> "" Then
        MettreAJour = MettreAJour & vbCr & vbCr & "Absent de cette consultation (laissé tel quel) :" & Left$(absentes, 500)
    End If
End Function

' Même place et même largeur que l'ancienne image.
Private Sub RemplacerFigure(ByVal ancienne As InlineShape, ByVal cle As String, ByVal absente As Boolean)
    Dim nouvelle As InlineShape, place As Range, largeur As Single, texte As String
    largeur = ancienne.Width
    texte = ancienne.AlternativeText
    Set place = ancienne.Range
    ancienne.Delete
    Set nouvelle = place.InlineShapes.AddPicture(Dossier() & "figures\" & IIf(absente, "absente", cle) & ".png", False, True, place)
    Redimensionner nouvelle, largeur
    nouvelle.Title = MARQUE & cle
    nouvelle.AlternativeText = texte
End Sub

' --- Lecture de la base par R -------------------------------------------------------------------

Private Function AnimalPret() As Boolean
    If Reglage("Animal") = "" Then VetNutri_ChoisirAnimal
    If Reglage("Animal") = "" Then Exit Function
    If dejaLu = Reglage("Animal") & "|" & Reglage("Consultation") Then
        AnimalPret = True
    Else
        AnimalPret = LireBase(Reglage("Animal"), Reglage("Consultation"))
    End If
End Function

Private Function LireBase(ByVal nom As String, ByVal jour As String) As Boolean
    Dim reponse As Variant
#If Mac Then
    MsgBox "Sur Mac, Word n'autorise pas une macro à lancer R. Employez un modèle à repères : vetnutriR::vn_remplir_word().", vbExclamation, TITRE
    Exit Function
#End If
    On Error GoTo Echec
    dejaLu = ""
    CreerDossier
    If Dir$(Dossier() & "reponse.txt") <> "" Then Kill Dossier() & "reponse.txt"
    EcrireTexte Dossier() & "demande.txt", "module=word" & vbCrLf & "animal=" & nom & vbCrLf & _
        "consultation=" & jour & vbCrLf
    System.Cursor = wdCursorWait
    LancerR
    System.Cursor = wdCursorNormal
    If Dir$(Dossier() & "reponse.txt") = "" Then
        MsgBox "R n'a pas répondu. Vérifiez que library(vetnutriR) fonctionne dans R, puis refaites vn_installer_word().", vbExclamation, TITRE
        Exit Function
    End If
    reponse = Split(LireTexte(Dossier() & "reponse.txt"), vbCrLf)
    If reponse(0) <> "OK" Then
        MsgBox reponse(1), vbExclamation, TITRE
        Exit Function
    End If
    dejaLu = nom & "|" & jour
    LireBase = True
    Exit Function
Echec:
    System.Cursor = wdCursorNormal
    MsgBox "Lecture impossible : " & Err.Description, vbExclamation, TITRE
End Function

' Attend la fin de R, sans fenêtre. Aucun chemin sur la ligne de commande (accents du nom d'utilisateur).
Private Sub LancerR()
    Dim interpreteur As Object
    Set interpreteur = CreateObject("WScript.Shell")
    interpreteur.CurrentDirectory = Dossier()
    interpreteur.Run """" & PROGRAMME_R & """ -e ""vetnutriR::vn_demande('demande.txt')""", 0, True
End Sub

Private Function Dossier() As String
    Dossier = Environ$("TEMP") & "\VetNutri\"
End Function

Private Sub CreerDossier()
    Dim chemin As String
    chemin = Left$(Dossier(), Len(Dossier()) - 1)
    If Dir$(chemin, vbDirectory) = "" Then MkDir chemin
End Sub

Private Function DerniereLecture() As String
    DerniereLecture = Split(LireTexte(Dossier() & "reponse.txt"), vbCrLf)(1)
End Function

' --- Choix dans une liste -----------------------------------------------------------------------

' Ligne choisie (clé, libellé, texte), ou Empty si l'utilisateur renonce.
Private Function Choisir(ByVal fichier As String, ByVal question As String, ByVal propose As String) As Variant
    Dim lignes As Variant, trouvees() As Variant, n As Long, i As Long
    Dim saisie As String, liste As String, reponse As String
    lignes = Tableau(fichier)
    saisie = propose
    Do
        saisie = InputBox(question, TITRE, saisie)
        If StrPtr(saisie) = 0 Then Exit Function
        ' La clé exacte : pas de liste
        Choisir = LigneDe(lignes, Trim$(saisie))
        If Not IsEmpty(Choisir) Then Exit Function
        n = 0
        ReDim trouvees(1 To LIGNES_LISTE)
        For i = LBound(lignes) To UBound(lignes)
            If n < LIGNES_LISTE And Correspond(lignes(i)(3), saisie) Then
                n = n + 1
                trouvees(n) = lignes(i)
            End If
        Next i
        If n = 0 Then
            MsgBox "Rien ne correspond à « " & saisie & " ».", vbExclamation, TITRE
        ElseIf n = 1 Then
            Choisir = trouvees(1)
            Exit Function
        Else
            liste = ""
            For i = 1 To n
                liste = liste & i & ". " & Left$(trouvees(i)(1), 38)
                If trouvees(i)(2) <> "" Then liste = liste & " : " & Left$(Replace(trouvees(i)(2), vbVerticalTab, " "), 18)
                liste = liste & vbCr
            Next i
            If n = LIGNES_LISTE Then liste = liste & "(liste coupée : précisez)" & vbCr
            reponse = InputBox(liste & "Numéro :", TITRE, "1")
            If StrPtr(reponse) = 0 Then Exit Function
            If Val(reponse) >= 1 And Val(reponse) <= n Then
                Choisir = trouvees(CLng(Val(reponse)))
                Exit Function
            End If
        End If
    Loop
End Function

' Chaque mot saisi figure dans le texte de recherche (sans accents ni capitales).
Private Function Correspond(ByVal texte As String, ByVal saisie As String) As Boolean
    Dim mot As Variant
    For Each mot In Split(SansAccents(saisie), " ")
        If InStr(1, texte, mot, vbBinaryCompare) = 0 Then Exit Function
    Next mot
    Correspond = True
End Function

Private Function SansAccents(ByVal texte As String) As String
    Const AVEC As String = "àâäáãçèéêëìíîïñòóôöõùúûüÿ"
    Const SANS As String = "aaaaaceeeeiiiinooooouuuuy"
    Dim i As Long
    texte = Replace(LCase$(Trim$(texte)), "œ", "oe")
    For i = 1 To Len(AVEC)
        texte = Replace(texte, Mid$(AVEC, i, 1), Mid$(SANS, i, 1))
    Next i
    SansAccents = texte
End Function

' --- Fichiers échangés avec R (UTF-16, une ligne par valeur, colonnes séparées par une tabulation) --

Private Function Tableau(ByVal fichier As String) As Variant
    Dim lignes As Variant, resultat() As Variant, i As Long
    lignes = Split(LireTexte(Dossier() & fichier), vbCrLf)
    ' La dernière ligne est vide
    ReDim resultat(0 To UBound(lignes) - 1)
    For i = 0 To UBound(lignes) - 1
        resultat(i) = Split(lignes(i), vbTab)
    Next i
    Tableau = resultat
End Function

Private Function LigneDe(ByVal lignes As Variant, ByVal cle As String) As Variant
    Dim i As Long
    LigneDe = Empty
    For i = LBound(lignes) To UBound(lignes)
        If StrComp(lignes(i)(0), cle, vbTextCompare) = 0 Then
            LigneDe = lignes(i)
            Exit Function
        End If
    Next i
End Function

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
    If Dir$(fichier) <> "" Then Kill fichier
    n = FreeFile
    Open fichier For Binary Access Write As #n
    Put #n, , octets
    Close #n
End Sub

' --- Réglages gardés dans le document -----------------------------------------------------------

Private Function Reglage(ByVal nom As String) As String
    Dim v As Variable
    For Each v In ActiveDocument.Variables
        If v.Name = "VetNutri" & nom Then Reglage = Trim$(v.Value)
    Next v
End Function

' Word efface une variable vide : une espace la garde
Private Sub EcrireReglage(ByVal nom As String, ByVal valeur As String)
    Dim v As Variable
    If valeur = "" Then valeur = " "
    For Each v In ActiveDocument.Variables
        If v.Name = "VetNutri" & nom Then
            v.Value = valeur
            Exit Sub
        End If
    Next v
    ActiveDocument.Variables.Add "VetNutri" & nom, valeur
End Sub
