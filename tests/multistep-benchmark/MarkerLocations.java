import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/** Reads only the synthetic S1 image over stdin. Never writes a capture. */
public final class MarkerLocations {
    static final int LIMIT=3_000_000;
    static class Area {
        int x=10000,y=10000,x2=-1,y2=-1,n=0;
        void include(int i,int j){x=Math.min(x,i);x2=Math.max(x2,i);y=Math.min(y,j);y2=Math.max(y2,j);n++;}
        boolean compact(int width) {
            int w=x2-x+1,h=y2-y+1;
            return w>width/25 && w<width/7 && Math.abs(w-h)<0.18*w && n>0.86*w*h;
        }
        int cx(){return (x+x2)/2;}
        int cy(){return (y+y2)/2;}
    }
    static int[] locate(byte[] jpeg)throws Exception {
        if(jpeg.length>LIMIT || jpeg.length<4 || jpeg[0]!=(byte)255 || jpeg[1]!=(byte)216)return null;
        BufferedImage img;
        try(var input=ImageIO.createImageInputStream(new ByteArrayInputStream(jpeg))){
            var candidates=ImageIO.getImageReaders(input);
            if(!candidates.hasNext())return null;
            ImageReader reader=candidates.next();
            try{
                reader.setInput(input,true,true);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if(w<400 || h<200 || w>2000 || h>1300 || w>h*2.4 || w<h*1.6) return null;
                img=reader.read(0);
            }finally {reader.dispose();}
        }
        int w=img.getWidth(),h=img.getHeight();
        Area left=new Area(),right=new Area();
        // Both entire rectangles must be visible. Never accept a marker touching or covered by an edge.
        for(int j=h/4;j<3*h/4;j++) for(int i=0;i<w;i++){
            int rgb=img.getRGB(i,j),r=rgb>>16&255,g=rgb>>8&255,b=rgb&255;
            if(r>163&&g<70&&b>122&&r>b)left.include(i,j);
            if(r<58&&g>122&&b>98&&g>b)right.include(i,j);
        }
        if(!left.compact(w)||!right.compact(w)||left.cx()>=w/3||right.cx()<=2*w/3||
                Math.abs(left.cy()-right.cy())>h/10)return null;
        return new int[]{w,h,left.cx(),left.cy(),right.cx(),right.cy()};
    }
    static void selfcheck()throws Exception {
        for(int w:new int[]{1000,800,500}){
            int h=52*w/100;
            var im=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
            var draw=im.createGraphics();
            draw.setColor(java.awt.Color.WHITE);draw.fillRect(0,0,w,h);
            draw.setColor(new java.awt.Color(216,19,177));draw.fillRect(w/10,h/2-w/25,2*w/25,2*w/25);
            draw.setColor(new java.awt.Color(11,171,139));draw.fillRect(8*w/10,h/2-w/25,2*w/25,2*w/25);
            try(var buf=new ByteArrayOutputStream()){
                ImageIO.write(im,"jpeg",buf);
                int[] pos=locate(buf.toByteArray());
                if(pos==null || Math.abs(pos[2]-w*0.14)>3 || Math.abs(pos[4]-w*0.84)>3) throw new AssertionError();
                buf.reset(); draw.setColor(java.awt.Color.WHITE);draw.fillRect(w*8/10,0,w/4,h);
                ImageIO.write(im,"jpeg",buf);
                if(locate(buf.toByteArray())!=null)throw new AssertionError();
            }
            draw.dispose();
        }
        System.out.println("S1_MARKERS_SELF_TEST OK");
    }
    public static void main(String[] args)throws Exception {
        ImageIO.setUseCache(false);
        if(args.length==1&&"--self-test".equals(args[0])){selfcheck();return;}
        if(args.length!=0) throw new IllegalArgumentException();
        byte[] jpeg=System.in.readNBytes(LIMIT+1);
        try{int[] pos=locate(jpeg); if(pos!=null)System.out.println(Arrays.toString(pos));}
        finally{Arrays.fill(jpeg,(byte)0);}
    }
}