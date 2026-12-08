const {request,showError}=require('../../utils/request');
Component({
  data:{schedule:null,busy:false},
  methods:{
    async open(){
      if(this.data.busy)return;
      this.setData({busy:true});
      try{this.setData({schedule:await request('/repair-work-schedule')});}
      catch(error){showError(error);}
      finally{this.setData({busy:false});}
    },
    close(){this.setData({schedule:null});}
  }
});
