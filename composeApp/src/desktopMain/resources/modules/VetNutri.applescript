-- VetNutri MP, Word and PowerPoint for Mac: the macros reach the application through this script,
-- because Office may not open files by itself. Written by VetNutri MP (Settings > Documents).
-- Only the exchange folder ~/.vetnutri_mp/modules is used, and only files with a simple name.

on sur(nom)
	do shell script "case " & quoted form of nom & " in *[!A-Za-z0-9.-]*|.*|'') exit 1;; esac"
	return quoted form of nom
end sur

on lire(nom)
	return do shell script "cat ~/.vetnutri_mp/modules/" & sur(nom) & " 2>/dev/null || sleep 0.3"
end lire

on deposer(parametre)
	set coupe to offset of "|" in parametre
	set nom to sur(text 1 thru (coupe - 1) of parametre)
	set contenu to text (coupe + 1) thru -1 of parametre
	do shell script "umask 077; cd ~/.vetnutri_mp/modules && printf '%s' " & quoted form of contenu & " > " & nom & ".nouveau && mv " & nom & ".nouveau " & nom
	return "oui"
end deposer

on retirer(numero)
	do shell script "rm -f ~/.vetnutri_mp/modules/" & sur(numero) & "[.-]*"
	return "oui"
end retirer

on image(nom)
	return do shell script "base64 < ~/.vetnutri_mp/modules/" & sur(nom)
end image

on maison(rien)
	return do shell script "printf '%s' \"$HOME\""
end maison

on ouvrir(rien)
	return do shell script "p=$(cat ~/.vetnutri_mp/modules/programme.txt 2>/dev/null); case \"$p\" in *.app/*) open \"${p%%.app/*}.app\" && printf oui;; esac; true"
end ouvrir
