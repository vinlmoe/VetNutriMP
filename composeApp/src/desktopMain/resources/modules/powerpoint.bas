' VetNutri MP : appeler sur des diapositives les valeurs, les tableaux et les graphiques d'une consultation.
' Module écrit par VetNutri MP (Paramètres > Documents). Commandes (onglet « VetNutri » du ruban) :
'   VetNutri_Inserer         une fenêtre où choisir l'animal, la consultation, puis ce qu'il faut insérer
'   VetNutri_Actualiser      relit la base et met à jour ce qui a été inséré
'   VetNutri_ChangerAnimal   reprend la présentation pour un autre animal ou une autre consultation

' ================================================================================================
' PowerPoint
' ================================================================================================

'<secours>
' Appelée par PowerPoint au chargement d'un complément fait à la main avec ce fichier.
Public Sub Auto_Open()
    VetNutri_Boutons
End Sub

Public Sub Auto_Close()
    On Error Resume Next
    Application.CommandBars(TITRE).Delete
End Sub

Public Sub VetNutri_Boutons()
    Dim barre As CommandBar
    Auto_Close
    Set barre = Application.CommandBars.Add(Name:=TITRE, Temporary:=True)
    AjouterBouton barre, "{{documents.macro.inserer}}", "VetNutri_Inserer"
    AjouterBouton barre, "{{documents.macro.actualiser}}", "VetNutri_Actualiser"
    AjouterBouton barre, "{{documents.macro.changerAnimal}}", "VetNutri_ChangerAnimal"
    barre.Visible = True
End Sub

'</secours>
Public Sub VetNutri_Inserer()
    Dim doc As Presentation, page As Slide, texte As TextRange, cadre As Shape, reponse As Variant, ligne As Variant
    If Not Pret() Then Exit Sub
    Set page = PageCourante()
    If page Is Nothing Then
        MsgBox "{{documents.macro.sansDiapositive}}", vbInformation, TITRE
        Exit Sub
    End If
    On Error GoTo Echec
    Set doc = ActivePresentation
    ' Curseur dans un texte : la valeur s'y écrit
    If ActiveWindow.Selection.Type = ppSelectionText Then
        Set texte = ActiveWindow.Selection.TextRange
        Set cadre = ActiveWindow.Selection.ShapeRange(1)
        If ActiveWindow.Selection.HasChildShapeRange Then Set cadre = ActiveWindow.Selection.ChildShapeRange(1)
    End If
    reponse = Demander(doc, "choisir")
    If Not IsEmpty(reponse) Then
        GarderDossiers doc, reponse
        DebutAnnulation
        For Each ligne In reponse
            If ligne(0) = "valeur" Then PoserValeur doc, page, texte, cadre, ligne
            If ligne(0) = "figure" Then PoserFigure doc, page, ligne
            If ligne(0) = "tableau" Then PoserTableau doc, page, ligne
        Next ligne
    End If
    Ranger
    Exit Sub
Echec:
    MsgBox Avec("{{documents.macro.echecInsertion}}", Err.Description), vbExclamation, TITRE
    Ranger
End Sub

Private Function PageCourante() As Slide
    On Error Resume Next
    Set PageCourante = Nothing
    Set PageCourante = ActiveWindow.View.Slide
End Function

' --- Insertion ----------------------------------------------------------------------------------

' Un cadre retient, dans ses étiquettes, les valeurs qu'il contient et le texte écrit pour chacune : la mise à jour
' cherche ce texte et le remplace. Colonnes : valeur, code, clé, description, texte.
Private Sub PoserValeur(ByVal doc As Presentation, ByVal page As Slide, ByVal texte As TextRange, ByVal cadre As Shape, ByVal ligne As Variant)
    Dim largeur As Single, n As Long
    If texte Is Nothing Then
        largeur = doc.PageSetup.SlideWidth
        Set cadre = page.Shapes.AddTextbox(msoTextOrientationHorizontal, largeur * 0.2, doc.PageSetup.SlideHeight * 0.45, largeur * 0.6, 40)
        cadre.TextFrame.TextRange.Text = ligne(4)
        cadre.TextFrame.TextRange.Font.Size = 24
    ElseIf texte.Length > 0 Then
        texte.Text = ligne(4)
    Else
        texte.InsertAfter ligne(4)
    End If
    n = 1
    Do While cadre.Tags.Item(ETIQUETTE & n) <> ""
        n = n + 1
    Loop
    cadre.Tags.Add ETIQUETTE & n, MARQUE & ligne(1) & ":" & ligne(2) & "|" & ligne(4)
End Sub

' Colonnes : figure, code, nom, description, fichier, largeur en centimètres.
Private Sub PoserFigure(ByVal doc As Presentation, ByVal page As Slide, ByVal ligne As Variant)
    Dim image As Shape
    Set image = page.Shapes.AddPicture(CheminFigure(ligne(4)), msoFalse, msoTrue, 0, 0)
    image.LockAspectRatio = msoTrue
    image.Width = Val(ligne(5)) * 72 / 2.54
    If image.Height > doc.PageSetup.SlideHeight * 0.95 Then image.Height = doc.PageSetup.SlideHeight * 0.95
    image.Left = (doc.PageSetup.SlideWidth - image.Width) / 2
    image.Top = (doc.PageSetup.SlideHeight - image.Height) / 2
    image.Tags.Add FIGURE, MARQUE & ligne(1) & ":" & ligne(2)
    image.AlternativeText = ligne(3)
End Sub

' Colonnes : tableau, code, nom, description, alignement des colonnes, rangées.
Private Sub PoserTableau(ByVal doc As Presentation, ByVal page As Slide, ByVal ligne As Variant)
    Dim forme As Object, largeur As Single
    largeur = doc.PageSetup.SlideWidth * IIf(Len(ligne(4)) > 3, 0.9, 0.6)
    Set forme = EcrireTableau(page, ligne, (doc.PageSetup.SlideWidth - largeur) / 2, doc.PageSetup.SlideHeight * 0.1, largeur, 0)
    If forme.Height < doc.PageSetup.SlideHeight * 0.9 Then forme.Top = (doc.PageSetup.SlideHeight - forme.Height) / 2
End Sub

' Taille des caractères 0 : selon le nombre de rangées, pour tenir sur la diapositive.
Private Function EcrireTableau(ByVal page As Object, ByVal ligne As Variant, ByVal gauche As Single, ByVal haut As Single, ByVal largeur As Single, ByVal taille As Single) As Object
    Dim forme As Object, lignesTableau As Variant, contenu As Variant, i As Long, j As Long, n As Long, sorte As String, c As Object
    lignesTableau = Rangees(ligne)
    n = Len(ligne(4))
    If taille = 0 Then
        Select Case UBound(lignesTableau) + 1
            Case Is <= 8: taille = 16
            Case Is <= 14: taille = 14
            Case Is <= 20: taille = 12
            Case Is <= 26: taille = 10
            Case Else: taille = 8
        End Select
        If n > 6 And taille > 12 Then taille = 12
    End If
    Set forme = page.Shapes.AddTable(UBound(lignesTableau) + 1, n, gauche, haut, largeur, (UBound(lignesTableau) + 1) * taille * 1.5)
    forme.Table.FirstRow = (Left$(lignesTableau(0), 1) = "E")
    For i = 0 To UBound(lignesTableau)
        sorte = Left$(lignesTableau(i), 1)
        contenu = Cellules(lignesTableau(i))
        If UBound(contenu) = 0 And n > 1 Then forme.Table.Cell(i + 1, 1).Merge forme.Table.Cell(i + 1, n)
        For j = 0 To UBound(contenu)
            Set c = forme.Table.Cell(i + 1, j + 1).Shape.TextFrame
            c.MarginTop = taille * 0.15
            c.MarginBottom = taille * 0.15
            c.TextRange.Text = contenu(j)
            c.TextRange.Font.Size = IIf(sorte = "N", taille * 0.8, taille)
            c.TextRange.Font.Bold = IIf(sorte = "E" Or sorte = "T", msoTrue, msoFalse)
            c.TextRange.Font.Italic = IIf(sorte = "G", msoTrue, msoFalse)
            c.TextRange.ParagraphFormat.Alignment = IIf(UBound(contenu) > 0 And Mid$(ligne(4), j + 1, 1) = "d", ppAlignRight, ppAlignLeft)
        Next j
        ' Les cellules vides gardaient la rangée haute : 18 points
        For j = UBound(contenu) + 1 To n - 1
            forme.Table.Cell(i + 1, j + 1).Shape.TextFrame.TextRange.Font.Size = IIf(sorte = "N", taille * 0.8, taille)
        Next j
        forme.Table.Rows(i + 1).Height = taille * 1.5
    Next i
    LargeursColonnes forme, lignesTableau, largeur
    forme.Tags.Add TABLEAU, MARQUE & ligne(1) & ":" & ligne(2)
    forme.Tags.Add TABLEAU_FORME, FormeTableau(ligne)
    forme.AlternativeText = ligne(3)
    Set EcrireTableau = forme
End Function

' Selon le texte le plus long de chaque colonne : entre 6 et 30 lettres comptent.
Private Sub LargeursColonnes(ByVal forme As Object, ByVal lignesTableau As Variant, ByVal largeur As Single)
    Dim lettres() As Long, contenu As Variant, rangee As Variant, j As Long, n As Long, total As Long
    n = forme.Table.Columns.Count
    ReDim lettres(1 To n)
    For j = 1 To n
        lettres(j) = 6
    Next j
    For Each rangee In lignesTableau
        contenu = Cellules(rangee)
        If UBound(contenu) = n - 1 Then
            For j = 1 To n
                If Len(contenu(j - 1)) > lettres(j) Then lettres(j) = Len(contenu(j - 1))
                If lettres(j) > 30 Then lettres(j) = 30
            Next j
        End If
    Next rangee
    For j = 1 To n
        total = total + lettres(j) + 2
    Next j
    For j = 1 To n
        forme.Table.Columns(j).Width = largeur * (lettres(j) + 2) / total
    Next j
End Sub

' --- Mise à jour --------------------------------------------------------------------------------

' Toutes les formes d'une diapositive, celles des groupes comprises.
Private Function Formes(ByVal page As Object) As Collection
    Dim forme As Object, membre As Object, toutes As Collection
    Set toutes = New Collection
    For Each forme In page.Shapes
        toutes.Add forme
        If forme.Type = msoGroup Then
            For Each membre In forme.GroupItems
                toutes.Add membre
            Next membre
        End If
    Next forme
    Set Formes = toutes
End Function

' Étiquettes « nom|valeur » d'une forme qui portent une valeur.
Private Function Valeurs(ByVal forme As Object) As Collection
    Dim i As Long, toutes As Collection
    Set toutes = New Collection
    For i = 1 To forme.Tags.Count
        If Left$(forme.Tags.Name(i), Len(ETIQUETTE)) = ETIQUETTE Then toutes.Add forme.Tags.Name(i) & "|" & forme.Tags.Value(i)
    Next i
    Set Valeurs = toutes
End Function

' Ce que la présentation contient, une ligne par valeur, par figure et par tableau.
Private Function Elements(ByVal doc As Object) As String
    Dim page As Object, forme As Variant, v As Variant, balise As String
    For Each page In doc.Slides
        For Each forme In Formes(page)
            For Each v In Valeurs(forme)
                balise = Split(v, "|", 3)(1)
                Elements = Elements & "element=" & Code(balise) & vbTab & "valeur" & vbTab & Nom(balise) & vbLf
            Next v
            balise = forme.Tags.Item(FIGURE)
            If EstMarque(balise) Then Elements = Elements & "element=" & Code(balise) & vbTab & "figure" & vbTab & Nom(balise) & vbLf
            balise = forme.Tags.Item(TABLEAU)
            If EstMarque(balise) Then Elements = Elements & "element=" & Code(balise) & vbTab & "tableau" & vbTab & Nom(balise) & vbLf
        Next forme
    Next page
End Function

' Écrit la réponse du logiciel dans la présentation et rend le bilan à montrer.
Private Function MettreAJour(ByVal doc As Object, ByVal reponse As Variant) As String
    Dim page As Object, forme As Variant, ligne As Variant, faites As Long, images As Long, faits As Long, aLaMain As String
    For Each page In doc.Slides
        For Each forme In Formes(page)
            MettreAJourTextes forme, reponse, page.SlideIndex, faites, aLaMain
            If EstMarque(forme.Tags.Item(FIGURE)) Then
                ligne = LigneDe(reponse, "figure", forme.Tags.Item(FIGURE))
                If Not IsEmpty(ligne) Then
                    If forme.Child Then
                        aLaMain = aLaMain & vbCr & "- " & Avec("{{documents.macro.diapositive}}", page.SlideIndex, "{{documents.macro.figureGroupee}}")
                    Else
                        RemplacerFigure page, forme, ligne
                        images = images + 1
                    End If
                End If
            ElseIf EstMarque(forme.Tags.Item(TABLEAU)) Then
                ligne = LigneDe(reponse, "tableau", forme.Tags.Item(TABLEAU))
                If Not IsEmpty(ligne) Then
                    RemplacerTableau page, forme, ligne
                    faits = faits + 1
                End If
            End If
        Next forme
    Next page
    MettreAJour = Bilan(reponse, faites, images, faits)
    If aLaMain <> "" Then MettreAJour = MettreAJour & vbCr & vbCr & "{{documents.macro.aLaMain}}" & Left$(aLaMain, 700)
End Function

' Valeurs d'une forme. Le remplacement se fait seulement s'il est sûr : le texte écrit la dernière fois est là autant
' de fois que de valeurs, et deux valeurs jusque-là égales ne deviennent pas différentes.
Private Sub MettreAJourTextes(ByVal forme As Object, ByVal reponse As Variant, ByVal diapositive As Long, ByRef faites As Long, ByRef aLaMain As String)
    Dim v As Variant, w As Variant, parts As Variant, autres As Variant, ligne As Variant, autre As Variant
    Dim retenues As Collection, sur As Boolean, egales As Long, trouvees As Long, i As Long, t As Variant
    Set retenues = New Collection
    For Each v In Valeurs(forme)
        parts = Split(v, "|", 3)
        ligne = LigneDe(reponse, "valeur", parts(1))
        If Not IsEmpty(ligne) Then
            sur = True
            egales = 0
            For Each w In Valeurs(forme)
                autres = Split(w, "|", 3)
                If autres(2) = parts(2) Then
                    egales = egales + 1
                    autre = LigneDe(reponse, "valeur", autres(1))
                    If IsEmpty(autre) Then
                        sur = False
                    ElseIf autre(4) <> ligne(4) Then
                        sur = False
                    End If
                End If
            Next w
            trouvees = Occurrences(forme, parts(2))
            If trouvees = 0 Then
                ' Effacée ou réécrite par l'utilisateur : dit une fois, puis oubliée
                aLaMain = aLaMain & vbCr & "- " & Avec("{{documents.macro.diapositive}}", diapositive, Avec("{{documents.macro.horsCadre}}", ligne(3), ligne(4)))
                forme.Tags.Delete parts(0)
            ElseIf ligne(4) = parts(2) Then
                faites = faites + 1
            ElseIf sur And trouvees = egales Then
                retenues.Add Array(parts(0), parts(1), parts(2), ligne(4))
            Else
                aLaMain = aLaMain & vbCr & "- " & Avec("{{documents.macro.diapositive}}", diapositive, ligne(3) & ", " & parts(2) & " -> " & ligne(4))
            End If
        End If
    Next v
    ' En deux temps, par un caractère réservé : une valeur écrite ne peut pas être reprise pour l'ancienne d'une autre
    For i = 1 To retenues.Count
        For Each t In Textes(forme)
            Substituer t, retenues(i)(2), ChrW$(&HE000 + i)
        Next t
    Next i
    For i = 1 To retenues.Count
        For Each t In Textes(forme)
            Substituer t, ChrW$(&HE000 + i), retenues(i)(3)
        Next t
        forme.Tags.Add retenues(i)(0), retenues(i)(1) & "|" & retenues(i)(3)
        faites = faites + 1
    Next i
End Sub

' Textes d'une forme : son cadre, ou les cellules d'un tableau.
Private Function Textes(ByVal forme As Object) As Collection
    Dim i As Long, j As Long, tous As Collection
    Set tous = New Collection
    If forme.HasTable Then
        For i = 1 To forme.Table.Rows.Count
            For j = 1 To forme.Table.Columns.Count
                tous.Add forme.Table.Cell(i, j).Shape.TextFrame.TextRange
            Next j
        Next i
    ElseIf forme.HasTextFrame Then
        tous.Add forme.TextFrame.TextRange
    End If
    Set Textes = tous
End Function

Private Function Occurrences(ByVal forme As Object, ByVal cherche As String) As Long
    Dim t As Variant, p As Long
    For Each t In Textes(forme)
        p = Position(t.Text, cherche, 1)
        Do While p > 0
            Occurrences = Occurrences + 1
            p = Position(t.Text, cherche, p + Len(cherche))
        Loop
    Next t
End Function

' Remplace en gardant la mise en forme.
Private Sub Substituer(ByVal t As Object, ByVal ancien As String, ByVal nouveau As String)
    Dim p As Long
    p = Position(t.Text, ancien, 1)
    Do While p > 0
        t.Characters(p, Len(ancien)).Text = nouveau
        p = Position(t.Text, ancien, p + Len(nouveau))
    Loop
End Sub

' Place d'un texte entier : « 4 kg » n'est pas trouvé dans « 14 kg » ni dans « 2,4 kg ».
Private Function Position(ByVal texte As String, ByVal cherche As String, ByVal depart As Long) As Long
    Dim p As Long
    p = InStr(depart, texte, cherche, vbBinaryCompare)
    Do While p > 0
        If Not Colle(Mid$(" " & texte, p, 1), Left$(cherche, 1)) And Not Colle(Mid$(texte & " ", p + Len(cherche), 1), Right$(cherche, 1)) Then Exit Do
        p = InStr(p + 1, texte, cherche, vbBinaryCompare)
    Loop
    Position = p
End Function

' Deux caractères voisins du même mot ou du même nombre.
Private Function Colle(ByVal voisin As String, ByVal bord As String) As Boolean
    If bord Like "[0-9]" Then
        Colle = voisin Like "[0-9.,]"
    ElseIf UCase$(bord) <> LCase$(bord) Then
        Colle = UCase$(voisin) <> LCase$(voisin)
    End If
End Function

' Même place, même largeur, même plan et mêmes animations que l'ancienne image.
Private Sub RemplacerFigure(ByVal page As Object, ByVal ancienne As Object, ByVal ligne As Variant)
    Dim nouvelle As Object
    Set nouvelle = page.Shapes.AddPicture(CheminFigure(ligne(4)), msoFalse, msoTrue, 0, 0)
    nouvelle.LockAspectRatio = msoTrue
    nouvelle.Width = ancienne.Width
    nouvelle.Left = ancienne.Left
    nouvelle.Top = ancienne.Top
    nouvelle.Tags.Add FIGURE, ancienne.Tags.Item(FIGURE)
    nouvelle.AlternativeText = ligne(3)
    Succeder ancienne, nouvelle
End Sub

' Mêmes rangées qu'avant : seuls les textes changent, la mise en forme reste. Sinon le tableau est refait à sa place.
Private Sub RemplacerTableau(ByVal page As Object, ByVal ancien As Object, ByVal ligne As Variant)
    Dim lignesTableau As Variant, contenu As Variant, i As Long, j As Long, t As Object
    lignesTableau = Rangees(ligne)
    If ancien.Tags.Item(TABLEAU_FORME) = FormeTableau(ligne) And ancien.Table.Rows.Count = UBound(lignesTableau) + 1 And ancien.Table.Columns.Count = Len(ligne(4)) Then
        For i = 0 To UBound(lignesTableau)
            contenu = Cellules(lignesTableau(i))
            For j = 0 To UBound(contenu)
                Set t = ancien.Table.Cell(i + 1, j + 1).Shape.TextFrame.TextRange
                If t.Text <> contenu(j) Then t.Text = contenu(j)
            Next j
        Next i
        ancien.AlternativeText = ligne(3)
    Else
        Succeder ancien, EcrireTableau(page, ligne, ancien.Left, ancien.Top, ancien.Width, 0)
    End If
End Sub

' La nouvelle forme prend le plan et les animations de l'ancienne, qui disparaît.
Private Sub Succeder(ByVal ancienne As Object, ByVal nouvelle As Object)
    Dim i As Long
    Do While nouvelle.ZOrderPosition > ancienne.ZOrderPosition + 1 And i < 1000
        nouvelle.ZOrder msoSendBackward
        i = i + 1
    Loop
    ReprendreAnimation ancienne, nouvelle
    ancienne.Delete
End Sub

' Une image sans animation refuse ces commandes.
Private Sub ReprendreAnimation(ByVal ancienne As Object, ByVal nouvelle As Object)
    On Error Resume Next
    ancienne.PickupAnimation
    If Err.Number = 0 Then nouvelle.ApplyAnimation
End Sub

' --- Animaux et consultations gardés dans la présentation ---------------------------------------

' PowerPoint met en capitales le nom d'une étiquette.
Private Function DossiersDuDocument(ByVal doc As Object) As String
    Dim i As Long, etiquetteDoc As String
    For i = 1 To doc.Tags.Count
        etiquetteDoc = LCase$(doc.Tags.Name(i))
        If etiquetteDoc = LCase$(COURANT) Then
            DossiersDuDocument = DossiersDuDocument & "courant=" & doc.Tags.Value(i) & vbLf
        ElseIf Left$(etiquetteDoc, Len(VARIABLE)) = LCase$(VARIABLE) Then
            DossiersDuDocument = DossiersDuDocument & "dossier=" & Mid$(etiquetteDoc, Len(VARIABLE) + 1) & vbTab & Join(Split(doc.Tags.Value(i), "|", 3), vbTab) & vbLf
        End If
    Next i
End Function

Private Sub EcrireVariable(ByVal doc As Object, ByVal nomVariable As String, ByVal valeur As String)
    doc.Tags.Add nomVariable, valeur
End Sub

Private Function DocumentActif() As Object
    Set DocumentActif = Nothing
    If Application.Windows.Count > 0 Then Set DocumentActif = ActivePresentation
End Function

' PowerPoint n'a pas de barre d'état à écrire.
Private Sub Patienter(ByVal texte As String)
End Sub

Private Sub DebutAnnulation()
    On Error Resume Next
    Application.StartNewUndoEntry
End Sub

Private Sub FinAnnulation()
End Sub
