"""Local high-resolution OCR for missing consumer CIBIL fields."""
from pathlib import Path

from app.classification import document_types as dt
from app.extraction.layout_matcher import OcrTokenBox
from app.extractors.base_extractor import ExtractionContext
from app.extractors.personal_cibil_extractor import PersonalCibilExtractor
from app.extractors.cibil_layout import EXCLUDED, TITLE


def _page(path, number, image):
    if path.suffix.lower()==".pdf":
        import pypdfium2 as pdfium
        pdf=pdfium.PdfDocument(str(path))
        try:
            return pdf[number-1].render(scale=300/72).to_pil().copy()
        finally:
            pdf.close()
    if image.width < 2200:
        return image.resize((2480,round(image.height*2480/image.width)))
    return image


def _enhance(crop):
    import cv2
    import numpy as np
    from PIL import Image, ImageOps
    gray=np.asarray(ImageOps.autocontrast(crop.convert("L"),cutoff=0.1))
    edges=cv2.Canny(gray,60,160)
    lines=cv2.HoughLinesP(edges,1,np.pi/720,60,minLineLength=max(70,crop.width//10),maxLineGap=20)
    if lines is not None:
        slopes=[np.degrees(np.arctan2(d-b,c-a)) for a,b,c,d in lines.reshape(-1,4) if abs(d-b)<.14*(c-a)]
        angle=float(np.median(slopes)) if slopes else 0
        if abs(angle)>.12:
            matrix=cv2.getRotationMatrix2D((crop.width/2,crop.height/2),angle,1)
            gray=cv2.warpAffine(gray,matrix,crop.size,borderValue=255)
    return Image.fromarray(gray)


def _gauge(crop,engine):
    """Find three aligned glyphs inside a semicircular dial, then read the glyphs alone."""
    import cv2
    import numpy as np
    from app.extraction.layout_matcher import OcrTokenBox
    w,h=crop.size
    binary=(np.asarray(crop)<170).astype("uint8")
    contours,_=cv2.findContours(binary,cv2.RETR_EXTERNAL,cv2.CHAIN_APPROX_SIMPLE)
    boxes=[cv2.boundingRect(c) for c in contours]
    hits=[]
    for x,y,width,height in boxes:
        if not (.07*w<width<.55*w and 1.42<width/height<2.35):
            continue
        region=binary[y:y+height,x:x+width]
        if region[int(height*.85):,int(width*.42):int(width*.58)].mean()>.8:
            continue
        digits=sorted((a,b,c,d) for a,b,c,d in boxes
                      if x+.1*width<a and a+c<x+.9*width and y+.32*height<b
                      and b+d<y+1.12*height and .19*height<d<.54*height and .15*d<c<1.1*d)
        if len(digits)!=3 or max(b for _,b,_,_ in digits)-min(b for _,b,_,_ in digits)>.08*height:
            continue
        l=digits[0][0];r=digits[-1][0]+digits[-1][2]
        t=min(b for _,b,_,_ in digits);u=max(b+d for _,b,_,d in digits)
        if abs((l+r)/2-(x+width/2))>.13*width or not .23*width<r-l<.65*width:
            continue
        pad=max(3,round((u-t)*.13))
        strip=crop.crop((l-pad,t-pad,r+pad,u+pad))
        txt,conf,_,err,_,_=engine.recognize_image_with_boxes(strip,prefer_tesseract=True,single_line=True)
        value=txt.strip()
        if not err and value.isdigit() and len(value)==3 and 300<=int(value)<=900:
            hits.append(OcrTokenBox(value,[l,t,r,u],conf))
    return hits[0] if len(hits)==1 else None


def recover(bundle,path:Path,number,text,image,engine):
    if EXCLUDED.search(text[:1800]) or (number!=1 and not TITLE.search(text)):
        return
    if path.suffix.lower()!=".pdf" and image is None:
        return
    present={c.semanticField for c in bundle.candidates if c.value.strip()}
    needed={"PERS_CIBIL_SCORE","PERS_CIBIL_DATE"}-present
    # A low-resolution OCR box can confuse similar digits inside the gauge.
    verify_dial=image is not None and any(c.semanticField=="PERS_CIBIL_SCORE"
        and c.boundingBox and c.value.isdigit() for c in bundle.candidates)
    if verify_dial:
        needed.add("PERS_CIBIL_SCORE")
    if not needed:
        return
    page=_page(path,number,image)
    w,h=page.size
    for field,region in (("PERS_CIBIL_DATE",(0,0,.59,.20)),("PERS_CIBIL_SCORE",(0,.14,1,.73))):
        if field not in needed:
            continue
        left,top,right,bottom=[round(r*s) for r,s in zip(region,(w,h,w,h))]
        crop=_enhance(page.crop((left,top,right,bottom)))
        words,conf,method,err,tokens,_=engine.recognize_image_with_boxes(
            crop,lang="eng",prefer_tesseract=True,sparse=True)
        if err:
            bundle.warnings.append(f"Page {number}: {field} regional OCR unavailable")
            continue
        if field=="PERS_CIBIL_SCORE" and not EXCLUDED.search(words[:1800]):
            import re
            if re.search(r"transunion\s+score|creditvision|cibil\s+score",words+"\n"+text,re.I):
                gauge=_gauge(crop,engine)
                if gauge:
                    from app.extraction.candidate_builder import make_candidate
                    box=gauge.bbox
                    candidate=make_candidate(field,"PROPRIETOR",gauge.text,number,
                        "Isolated consumer CIBIL gauge: "+gauge.text,"POSITION_BASED",
                        dt.PERSONAL_CIBIL,gauge.confidence,bounding_box=[box[0],box[1]+top,box[2],box[3]+top],
                        source_label="CIBIL Score",page_width=w,page_height=h,ocr_engine=method+":gauge")
                    bundle.candidates[:]=[c for c in bundle.candidates if c.semanticField!=field]
                    bundle.candidates.append(candidate)
                    for fact in bundle.credit_facts:
                        if fact.bureau=="CIBIL" and fact.reportScope=="PERSONAL":
                            fact.scoreOrRank=candidate.value
                    continue
        if field in present:
            continue
        mapped=[OcrTokenBox(t.text,[t.bbox[0]+left,t.bbox[1]+top,t.bbox[2]+left,t.bbox[3]+top],t.confidence) for t in tokens]
        ctx=ExtractionContext(dt.PERSONAL_CIBIL,words,number,ocr_confidence=conf,tokens=mapped,page_dims=(w,h))
        retried=PersonalCibilExtractor().extract(ctx)
        found_score=False
        for c in retried.candidates:
            if c.semanticField!=field or not c.value.strip():
                continue
            c.ocrEngine=method+":regional"
            bundle.candidates.append(c)
            found_score=True
            for fact in bundle.credit_facts:
                if fact.bureau=="CIBIL" and fact.reportScope=="PERSONAL":
                    if field=="PERS_CIBIL_SCORE":
                        fact.scoreOrRank=c.value
                    else:
                        fact.reportDate=c.value
            break
        # Fallback to PaddleOCR on colored CIBIL score gauges when Tesseract missed the score
        if field=="PERS_CIBIL_SCORE" and not found_score and engine.is_paddle_available():
            p_left,p_top,p_right,p_bottom=0,round(0.25*h),round(0.60*w),round(0.78*h)
            p_crop=page.crop((p_left,p_top,p_right,p_bottom))
            pw_txt,p_conf,p_meth,p_err,p_toks,_=engine.recognize_image_with_boxes(p_crop,lang="eng",prefer_tesseract=False)
            if not p_err and p_toks:
                p_mapped=[OcrTokenBox(t.text,[t.bbox[0]+p_left,t.bbox[1]+p_top,t.bbox[2]+p_left,t.bbox[3]+p_top],t.confidence) for t in p_toks]
                p_ctx=ExtractionContext(dt.PERSONAL_CIBIL,pw_txt,number,ocr_confidence=p_conf,tokens=p_mapped,page_dims=(w,h))
                p_retried=PersonalCibilExtractor().extract(p_ctx)
                for c in p_retried.candidates:
                    if c.semanticField!=field or not c.value.strip():
                        continue
                    c.ocrEngine=f"{p_meth}:regional_gauge"
                    bundle.candidates.append(c)
                    for fact in bundle.credit_facts:
                        if fact.bureau=="CIBIL" and fact.reportScope=="PERSONAL":
                            fact.scoreOrRank=c.value
                    break
