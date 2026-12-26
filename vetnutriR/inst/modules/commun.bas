Attribute VB_Name = "VetNutri"
Option Explicit

@DESCRIPTION@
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
' Marque d'une valeur ou d'une figure : vetnutri:code:nom ; le code désigne un animal et une consultation du document
Private Const MARQUE As String = "vetnutri:"
' Réglages du document : VetNutri_code = animal|consultation|libellé
Private Const VARIABLE As String = "VetNutri_"
Private Const COURANT As String = "VetNutriCourant"
' Étiquettes d'une forme de PowerPoint : une figure, ou les valeurs écrites dans son texte
Private Const FIGURE As String = "VETNUTRI_FIGURE"
Private Const ETIQUETTE As String = "VETNUTRI_VALEUR"

Private enAttente As Boolean
Private abandon As Boolean
Private dossier As String

' ================================================================================================
' Partie commune à Word et à PowerPoint : échange avec R
' ================================================================================================

Public Sub VetNutri_Actualiser()
    Relire "actualiser"
End Sub

Public Sub VetNutri_ChangerAnimal()
    Relire "animal"
End Sub

Private Sub Relire(ByVal action As String)
    Dim doc As Object, reponse As Variant, bilan As String
    If Not Pret() Then Exit Sub
    On Error GoTo Echec
    Set doc = DocumentActif()
    If Elements(doc) = "" Then
        MsgBox "Ce document ne contient encore rien de VetNutri : commencez par la macro VetNutri_Inserer.", vbInformation, TITRE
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
    MsgBox "Mise à jour impossible : " & Err.Description, vbExclamation, TITRE
    Ranger
End Sub

Private Sub AjouterBouton(ByVal barre As CommandBar, ByVal texte As String, ByVal commande As String)
    Dim bouton As CommandBarButton
    Set bouton = barre.Controls.Add(Type:=msoControlButton)
    bouton.Style = msoButtonCaption
    bouton.Caption = texte
    bouton.OnAction = commande
End Sub

' Vrai si une macro peut commencer : un document ouvert, pas d'autre fenêtre VetNutri en attente.
Private Function Pret() As Boolean
#If Mac Then
    MsgBox "Sur Mac, une macro ne peut pas lancer R. Employez un modèle à repères : vetnutriR::vn_remplir_@MODULE@().", vbExclamation, TITRE
#Else
    If enAttente Then
        If MsgBox("VetNutri attend déjà une réponse. L'abandonner ?", vbYesNo + vbQuestion, TITRE) = vbYes Then abandon = True
    ElseIf DocumentActif() Is Nothing Then
        MsgBox "Ouvrez d'abord un fichier.", vbInformation, TITRE
    Else
        Pret = True
    End If
#End If
End Function

' Écrit la demande, attend R et rend ses lignes, chacune coupée en colonnes ; Empty si l'utilisateur renonce ou si R
' refuse (le message est alors montré). Fichiers en UTF-16, colonnes séparées par une tabulation.
Private Function Demander(ByVal doc As Object, ByVal action As String) As Variant
    Dim lignes As Variant, resultat() As Variant, i As Long
    Demander = Empty
    CreerDossier
    EcrireTexte dossier & "demande.txt", "module=@MODULE@" & vbCrLf & "action=" & action & vbCrLf & _
        DossiersDuDocument(doc) & Elements(doc)
    If Not LancerR(action) Then Exit Function
    If Dir$(dossier & "reponse.txt") = "" Then
        MsgBox "R n'a pas répondu. Vérifiez que library(vetnutriR) fonctionne dans R, puis refaites vn_installer_@MODULE@().", vbExclamation, TITRE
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

' Lance R sans fenêtre noire et attend sa fin sans bloquer le document. Faux si l'utilisateur abandonne.
' Aucun chemin d'échange sur la ligne de commande (accents du nom d'utilisateur).
Private Function LancerR(ByVal action As String) As Boolean
    Dim interpreteur As Object, devant As Boolean
    Set interpreteur = CreateObject("WScript.Shell")
    interpreteur.CurrentDirectory = dossier
    interpreteur.Run "cmd /c """"" & PROGRAMME_R & """ -e ""vetnutriR::vn_demande('demande.txt')"" & echo fini> fini.txt""", 0, False
    interpreteur.CurrentDirectory = Environ$("TEMP")
    enAttente = True
    abandon = False
    Patienter IIf(action = "actualiser", "VetNutri : lecture de la base…", "VetNutri : choisissez dans la fenêtre qui s'ouvre…")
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
    Patienter ""
    If LancerR And devant Then Application.Activate
End Function

' La fenêtre peut s'ouvrir derrière le document.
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
    FinAnnulation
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

#If Mac Then
Private Sub Sleep(ByVal duree As Long)
End Sub
#End If
