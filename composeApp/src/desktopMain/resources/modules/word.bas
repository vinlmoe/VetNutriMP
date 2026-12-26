' VetNutri MP : appeler dans un document Word les valeurs, les tableaux et les graphiques d'une consultation.
' Module écrit par VetNutri MP (Paramètres > Documents). Commandes (onglet « VetNutri » du ruban, ou Alt+F8) :
'   VetNutri_Inserer         une fenêtre où choisir l'animal, la consultation, puis ce qu'il faut insérer
'   VetNutri_Actualiser      relit la base et met à jour ce qui a été inséré
'   VetNutri_ChangerAnimal   reprend le document pour un autre animal ou une autre consultation

' ================================================================================================
' Word
' ================================================================================================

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
        DebutAnnulation
        SortirDeLaValeur place
        For Each ligne In reponse
            If ligne(0) = "valeur" Then PoserValeur place, ligne
            If ligne(0) = "figure" Then PoserFigure place, ligne
            If ligne(0) = "tableau" Then PoserTableau place, ligne
        Next ligne
    End If
    Ranger
    Exit Sub
Echec:
    MsgBox Avec("{{documents.macro.echecInsertion}}", Err.Description), vbExclamation, TITRE
    Ranger
End Sub

'<secours>
' À lancer une fois quand ce fichier est importé à la main : boutons dans l'onglet « Compléments » du ruban.
Public Sub VetNutri_Boutons()
    Dim barre As CommandBar
    CustomizationContext = NormalTemplate
    On Error Resume Next
    CommandBars(TITRE).Delete
    On Error GoTo 0
    Set barre = CommandBars.Add(Name:=TITRE, Temporary:=False)
    AjouterBouton barre, "{{documents.macro.inserer}}", "VetNutri_Inserer"
    AjouterBouton barre, "{{documents.macro.actualiser}}", "VetNutri_Actualiser"
    AjouterBouton barre, "{{documents.macro.changerAnimal}}", "VetNutri_ChangerAnimal"
    barre.Visible = True
    MsgBox "{{documents.macro.boutons}}", vbInformation, TITRE
End Sub

'</secours>
' --- Insertion ----------------------------------------------------------------------------------

' Curseur resté dans une valeur ou un tableau déjà inséré : écrire après.
Private Sub SortirDeLaValeur(ByVal place As Range)
    Dim c As ContentControl
    Set c = place.ParentContentControl
    If Not c Is Nothing Then
        If EstMarque(c.Tag) Then place.SetRange c.Range.End + 1, c.Range.End + 1
    End If
    If place.Information(wdWithInTable) Then
        If EstMarque(place.Tables(1).Title) Then place.SetRange place.Tables(1).Range.End, place.Tables(1).Range.End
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
    Set image = place.InlineShapes.AddPicture(CheminFigure(ligne(4)), False, True, place)
    Redimensionner image, CentimetersToPoints(Val(ligne(5)))
    image.Title = MARQUE & ligne(1) & ":" & ligne(2)
    image.AlternativeText = ligne(3)
    Selection.SetRange image.Range.End, image.Range.End
End Sub

' Un tableau porte son nom dans son titre (Propriétés du tableau, texte de remplacement).
' Colonnes : tableau, code, nom, description, alignement des colonnes, rangées.
Private Sub PoserTableau(ByVal place As Range, ByVal ligne As Variant)
    Dim t As Table
    place.Collapse wdCollapseEnd
    Set t = EcrireTableau(place, ligne)
    Selection.SetRange t.Range.End, t.Range.End
End Sub

' Écrit d'un bloc puis converti : bien plus rapide que cellule par cellule.
Private Function EcrireTableau(ByVal place As Range, ByVal ligne As Variant) As Table
    Dim lignesTableau As Variant, contenu As Variant, i As Long, texte As String, t As Table, apart As Boolean
    lignesTableau = Rangees(ligne)
    For i = 0 To UBound(lignesTableau)
        contenu = Cellules(lignesTableau(i))
        texte = texte & Join(contenu, vbTab) & String$(Len(ligne(4)) - 1 - UBound(contenu), vbTab) & vbCr
    Next i
    ' Au milieu d'un paragraphe ou juste sous un autre tableau : un paragraphe de plus entre les deux
    apart = (place.Start > place.Paragraphs(1).Range.Start)
    If Not apart Then
        If Not place.Paragraphs(1).Previous Is Nothing Then apart = place.Paragraphs(1).Previous.Range.Information(wdWithInTable) And Not place.Information(wdWithInTable)
    End If
    If apart Then
        place.InsertBefore vbCr
        place.Collapse wdCollapseEnd
    End If
    place.InsertAfter texte
    Set t = place.ConvertToTable(Separator:=wdSeparateByTabs, NumRows:=UBound(lignesTableau) + 1, NumColumns:=Len(ligne(4)), ApplyBorders:=False)
    t.Title = MARQUE & ligne(1) & ":" & ligne(2)
    t.Descr = ligne(3)
    Presenter t, ligne
    Set EcrireTableau = t
End Function

' Filets en haut, sous l'en-tête et en bas ; nombres à droite.
Private Sub Presenter(ByVal t As Table, ByVal ligne As Variant)
    Dim lignesTableau As Variant, i As Long, j As Long, sorte As String, derniere As Long, c As Cell
    lignesTableau = Rangees(ligne)
    t.Range.Style = wdStyleNormal
    t.Range.ParagraphFormat.SpaceBefore = 1
    t.Range.ParagraphFormat.SpaceAfter = 1
    t.Range.ParagraphFormat.LineSpacingRule = wdLineSpaceSingle
    t.Range.ParagraphFormat.FirstLineIndent = 0
    t.Range.ParagraphFormat.Alignment = wdAlignParagraphLeft
    If Len(ligne(4)) > 6 Then t.Range.Font.Size = 8 Else t.Range.Font.Size = 10
    t.Rows.AllowBreakAcrossPages = False
    For j = 1 To Len(ligne(4))
        If Mid$(ligne(4), j, 1) = "d" Then
            For Each c In t.Columns(j).Cells
                c.Range.ParagraphFormat.Alignment = wdAlignParagraphRight
            Next c
        End If
    Next j
    t.AutoFitBehavior wdAutoFitContent
    t.AutoFitBehavior wdAutoFitWindow
    derniere = t.Rows.Count
    Do While derniere > 1 And Left$(lignesTableau(derniere - 1), 1) = "N"
        derniere = derniere - 1
    Loop
    Filet t, 1, wdBorderTop
    Filet t, derniere, wdBorderBottom
    ' De bas en haut, les cellules réunies en dernier : une colonne n'existe plus ensuite
    For i = t.Rows.Count To 1 Step -1
        sorte = Left$(lignesTableau(i - 1), 1)
        Select Case sorte
            Case "E"
                t.Rows(i).Range.Font.Bold = True
                Filet t, i, wdBorderBottom
            Case "T"
                t.Rows(i).Range.Font.Bold = True
                If i > 1 Then
                    If Left$(lignesTableau(i - 2), 1) <> "T" Then Filet t, i, wdBorderTop
                End If
            Case "G", "N"
                If Len(ligne(4)) > 1 Then t.Rows(i).Cells.Merge
                t.Cell(i, 1).Range.Text = Mid$(lignesTableau(i - 1), 2)
                t.Cell(i, 1).Range.ParagraphFormat.Alignment = wdAlignParagraphLeft
                If sorte = "G" Then
                    t.Cell(i, 1).Range.Font.Italic = True
                    t.Cell(i, 1).Range.ParagraphFormat.KeepWithNext = True
                Else
                    t.Cell(i, 1).Range.Font.Size = 8
                End If
        End Select
    Next i
    If Left$(lignesTableau(0), 1) = "E" Then t.Rows(1).HeadingFormat = True
End Sub

Private Sub Filet(ByVal t As Table, ByVal rangee As Long, ByVal cote As Long)
    t.Rows(rangee).Borders(cote).LineStyle = wdLineStyleSingle
    t.Rows(rangee).Borders(cote).LineWidth = wdLineWidth075pt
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

' Tableaux d'une partie, ceux placés dans la cellule d'un autre compris.
Private Function TableauxDe(ByVal porteur As Object) As Collection
    Dim t As Table, dedans As Variant, tous As Collection
    Set tous = New Collection
    For Each t In porteur.Tables
        tous.Add t
        For Each dedans In TableauxDe(t)
            tous.Add dedans
        Next dedans
    Next t
    Set TableauxDe = tous
End Function

' Ce que le document contient, une ligne par valeur, par figure et par tableau.
Private Function Elements(ByVal doc As Document) As String
    Dim partie As Variant, c As ContentControl, image As InlineShape, t As Variant
    For Each partie In Parties(doc)
        For Each c In partie.ContentControls
            If EstMarque(c.Tag) Then Elements = Elements & "element=" & Code(c.Tag) & vbTab & "valeur" & vbTab & Nom(c.Tag) & vbLf
        Next c
        For Each image In partie.InlineShapes
            If EstMarque(image.Title) Then Elements = Elements & "element=" & Code(image.Title) & vbTab & "figure" & vbTab & Nom(image.Title) & vbLf
        Next image
        For Each t In TableauxDe(partie)
            If EstMarque(t.Title) Then Elements = Elements & "element=" & Code(t.Title) & vbTab & "tableau" & vbTab & Nom(t.Title) & vbLf
        Next t
    Next partie
End Function

' Écrit la réponse du logiciel dans le document et rend le bilan à montrer.
Private Function MettreAJour(ByVal doc As Document, ByVal reponse As Variant) As String
    Dim partie As Variant, c As ContentControl, i As Long, ligne As Variant, faites As Long, images As Long, faits As Long, tableauxDoc As Collection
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
        Set tableauxDoc = TableauxDe(partie)
        For i = tableauxDoc.Count To 1 Step -1
            If EstMarque(tableauxDoc(i).Title) Then
                ligne = LigneDe(reponse, "tableau", tableauxDoc(i).Title)
                If Not IsEmpty(ligne) Then
                    RemplacerTableau tableauxDoc(i), ligne
                    faits = faits + 1
                End If
            End If
        Next i
    Next partie
    MettreAJour = Bilan(reponse, faites, images, faits)
End Function

' Même place et même largeur que l'ancienne image.
Private Sub RemplacerFigure(ByVal ancienne As InlineShape, ByVal ligne As Variant)
    Dim nouvelle As InlineShape, place As Range, largeur As Single, marqueAncienne As String
    largeur = ancienne.Width
    marqueAncienne = ancienne.Title
    Set place = ancienne.Range
    ancienne.Delete
    Set nouvelle = place.InlineShapes.AddPicture(CheminFigure(ligne(4)), False, True, place)
    Redimensionner nouvelle, largeur
    nouvelle.Title = marqueAncienne
    nouvelle.AlternativeText = ligne(3)
End Sub

' Mêmes rangées qu'avant : seuls les textes changent, la mise en forme reste. Sinon le tableau est refait à sa place.
Private Sub RemplacerTableau(ByVal ancien As Table, ByVal ligne As Variant)
    Dim lignesTableau As Variant, textes As Variant, i As Long, j As Long, place As Range, nouveau As Table, presentation As String
    lignesTableau = Rangees(ligne)
    ancien.Descr = ligne(3)
    If MemesRangees(ancien, ligne) Then
        For i = 0 To UBound(lignesTableau)
            textes = Cellules(lignesTableau(i))
            For j = 0 To UBound(textes)
                If TexteCellule(ancien.Cell(i + 1, j + 1)) <> textes(j) Then ancien.Cell(i + 1, j + 1).Range.Text = textes(j)
            Next j
        Next i
    Else
        presentation = ancien.Style
        Set place = ancien.Range
        ancien.Delete
        place.Collapse wdCollapseStart
        Set nouveau = EcrireTableau(place, ligne)
        If nouveau.Style <> presentation Then nouveau.Style = presentation
    End If
End Sub

' Une cellule par rangée d'intertitre ou de note, une par colonne ailleurs. Un tableau que Word ne sait plus lire ainsi est refait.
Private Function MemesRangees(ByVal t As Table, ByVal ligne As Variant) As Boolean
    Dim lignesTableau As Variant, i As Long
    On Error GoTo Autre
    lignesTableau = Rangees(ligne)
    If t.Rows.Count <> UBound(lignesTableau) + 1 Then Exit Function
    For i = 0 To UBound(lignesTableau)
        If t.Rows(i + 1).Cells.Count <> UBound(Cellules(lignesTableau(i))) + 1 Then Exit Function
    Next i
    MemesRangees = True
Autre:
End Function

' Sans la marque de fin de cellule.
Private Function TexteCellule(ByVal c As Cell) As String
    TexteCellule = c.Range.Text
    If Len(TexteCellule) >= 2 Then TexteCellule = Left$(TexteCellule, Len(TexteCellule) - 2)
End Function

' --- Animaux et consultations gardés dans le document -------------------------------------------

Private Function DossiersDuDocument(ByVal doc As Document) As String
    Dim v As Variable
    For Each v In doc.Variables
        If v.Name = COURANT Then
            DossiersDuDocument = DossiersDuDocument & "courant=" & v.Value & vbLf
        ElseIf Left$(v.Name, Len(VARIABLE)) = VARIABLE Then
            DossiersDuDocument = DossiersDuDocument & "dossier=" & Mid$(v.Name, Len(VARIABLE) + 1) & vbTab & Join(Split(v.Value, "|", 3), vbTab) & vbLf
        End If
    Next v
End Function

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

Private Function DocumentActif() As Object
    Set DocumentActif = Nothing
    If Documents.Count > 0 Then Set DocumentActif = ActiveDocument
End Function

Private Sub Patienter(ByVal texte As String)
    Application.StatusBar = texte
End Sub

' Une insertion ou une mise à jour s'annule d'un seul Ctrl+Z, là où Word le permet.
Private Sub DebutAnnulation()
    On Error Resume Next
    Application.UndoRecord.StartCustomRecord TITRE
End Sub

Private Sub FinAnnulation()
    On Error Resume Next
    If Application.UndoRecord.IsRecordingCustomRecord Then Application.UndoRecord.EndCustomRecord
End Sub
