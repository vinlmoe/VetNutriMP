' VetNutri MP : appeler dans un document Word les valeurs et les graphiques d'une consultation.
' Fichier écrit par vetnutriR::vn_installer_word(). Macros (Alt+F8) :
'   VetNutri_Inserer         une fenêtre où choisir l'animal, la consultation, puis un graphique ou une valeur
'   VetNutri_Actualiser      relit la base et met à jour ce qui a été inséré
'   VetNutri_ChangerAnimal   reprend le document pour un autre animal ou une autre consultation
'   VetNutri_Boutons         à lancer une fois : ces trois commandes en boutons, onglet « Compléments » du ruban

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
        Next ligne
    End If
    Ranger
    Exit Sub
Echec:
    MsgBox "Insertion impossible : " & Err.Description, vbExclamation, TITRE
    Ranger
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

' Une insertion ou une mise à jour s'annule d'un seul Ctrl+Z.
Private Sub DebutAnnulation()
    Application.UndoRecord.StartCustomRecord TITRE
End Sub

Private Sub FinAnnulation()
    If Application.UndoRecord.IsRecordingCustomRecord Then Application.UndoRecord.EndCustomRecord
End Sub
